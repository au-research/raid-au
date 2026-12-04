package au.org.raid.orcidupdater.work;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.invitation.InvitationSendService;
import au.org.raid.orcidupdater.orcid.OrcidRaid;
import au.org.raid.orcidupdater.orcid.OrcidWriter;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import au.org.raid.orcidupdater.raidapi.RaidApiUnavailableException;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient;
import au.org.raid.orcidupdater.serviceauth.ServiceTokenException;
import au.org.raid.orcidupdater.status.ContributorStatus;
import au.org.raid.orcidupdater.status.ContributorStatusService;
import au.org.raid.orcidupdater.work.WorkRepository.WorkItem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Works through the queue (RAID-1005): pushes statuses to the RAiD API and brings RAiDs' ORCID
 * entries in step. When the RAiD API or Keycloak can't be reached, the item is tried again later,
 * waiting longer each time. A failed ORCID write is not retried here: the writer records it on the
 * entry, and the next change to the RAiD tries again (Decision Q6 on RAID-975).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkProcessor {
    static final String OPEN_ACCESS = RaidApiClient.OPEN_ACCESS;
    /** Bounds the doubling, so a large max-attempts setting can't overflow the wait. */
    private static final int MAX_BACKOFF_DOUBLINGS = 16;

    private final WorkRepository workRepository;
    private final WorkQueue workQueue;
    private final RaidServiceClient raidServiceClient;
    private final ContributorStatusService statusService;
    private final OrcidWriter orcidWriter;
    private final IdReplacementService idReplacementService;
    private final InvitationSendService invitationSendService;
    private final WorkMetrics workMetrics;
    private final OrcidUpdaterProperties properties;
    private final Clock clock;

    /**
     * One poll: keeps taking batches while they come back full, so a backlog doesn't wait a poll
     * per batch. A failure (e.g. the database down) is logged and counted; the next poll tries again.
     */
    public void poll() {
        try {
            while (processDue() >= properties.getWork().getBatchSize()) {
                log.debug("Full batch processed; taking the next");
            }
        } catch (final RuntimeException e) {
            workMetrics.pollFailed();
            log.error("Work queue poll failed", e);
        }
    }

    /** @return how many items were taken, so the caller can carry on while the queue is full */
    public int processDue() {
        final var work = properties.getWork();
        final var now = clock.instant();
        final var expired = workRepository.requestStatusForExpiredInvitations(now);
        if (expired > 0) {
            log.info("{} expired invitation(s) queued as status changes", expired);
        }
        final var items = workRepository.claimDue(now, now.plus(work.getClaimTimeout()), work.getBatchSize());
        items.forEach(this::process);
        return items.size();
    }

    void process(final WorkItem item) {
        try {
            switch (item.kind()) {
                case STATUS -> pushStatus(item.key());
                case RAID_SYNC -> syncRaid(item.key());
                case ID_REPLACEMENT -> idReplacementService.replace(UUID.fromString(item.key()));
                case INVITATION_SEND -> {
                    final var checkAgainAt = invitationSendService.sendWhenReady(UUID.fromString(item.key()));
                    if (checkAgainAt.isPresent()) {
                        workRepository.postpone(item, checkAgainAt.get());
                        return;
                    }
                }
            }
            workRepository.complete(item);
        } catch (final RaidApiUnavailableException | ServiceTokenException e) {
            retryLater(item, e.getMessage());
        } catch (final RuntimeException e) {
            // unexpected: the message could hold anything, so only the type is stored
            log.error("{}: unexpected failure", describe(item), e);
            retryLater(item, "Unexpected " + e.getClass().getSimpleName() + "; see the updater's log");
        }
    }

    private void pushStatus(final String orcidId) {
        final var status = statusService.statusOf(orcidId);
        if (!raidServiceClient.updateContributorStatus(orcidId, status)) {
            log.info("Status {} not set: the RAiD API has no contributor with this iD", status);
        } else {
            log.info("Status {} set for a contributor", status);
        }
        if (status == ContributorStatus.AUTHENTICATED) {
            // newly authenticated: write every RAiD that already names them
            final var handles = raidServiceClient.findHandlesByContributor(orcidId);
            handles.forEach(workQueue::requestRaidSync);
            log.info("Contributor authenticated; {} RAiD(s) queued for ORCID", handles.size());
        }
    }

    private void syncRaid(final String handle) {
        final var raid = raidServiceClient.findRaid(handle);
        if (raid.isEmpty()) {
            log.warn("RAiD {} not found in the RAiD API; nothing written to ORCID", handle);
            return;
        }
        if (!RaidApiClient.isOpen(raid.get())) {
            // written when the embargo ends: the RAiD API's access handler saves the RAiD as open,
            // and that save notifies the updater again
            log.info("RAiD {} is not open access; held back from ORCID", handle);
            return;
        }
        final var outcomes = orcidWriter.sync(OrcidRaid.fromApi(handle, raid.get()));
        log.info("RAiD {} synced to ORCID: {}", handle, outcomeCounts(outcomes));
    }

    /**
     * The item as it appears in the log. A STATUS item's key is the contributor's ORCID iD, which
     * is kept out of the log; a RAID_SYNC item's key is the RAiD handle, and an ID_REPLACEMENT or
     * INVITATION_SEND item's is the invitation id.
     */
    static String describe(final WorkItem item) {
        return switch (item.kind()) {
            case STATUS -> "STATUS for a contributor";
            case RAID_SYNC -> "RAID_SYNC " + item.key();
            case ID_REPLACEMENT -> "ID_REPLACEMENT for invitation " + item.key();
            case INVITATION_SEND -> "INVITATION_SEND for invitation " + item.key();
        };
    }

    /** How many contributors had each outcome, in outcome order, without their ORCID iDs. */
    static Map<OrcidWriter.Outcome, Long> outcomeCounts(final List<OrcidWriter.EntryOutcome> outcomes) {
        return outcomes.stream().collect(Collectors.groupingBy(OrcidWriter.EntryOutcome::outcome,
                () -> new EnumMap<>(OrcidWriter.Outcome.class), Collectors.counting()));
    }

    private void retryLater(final WorkItem item, final String failure) {
        final var work = properties.getWork();
        final var now = clock.instant();
        final Instant nextAttemptAt;
        if (item.attempts() + 1 >= work.getMaxAttempts()) {
            nextAttemptAt = null;
            log.error("{}: gave up after {} attempts: {}", describe(item), item.attempts() + 1, failure);
        } else {
            nextAttemptAt = now.plus(work.getInitialBackoff()
                    .multipliedBy(1L << Math.min(item.attempts(), MAX_BACKOFF_DOUBLINGS)));
            log.warn("{}: attempt {} failed, trying again at {}: {}",
                    describe(item), item.attempts() + 1, nextAttemptAt, failure);
        }
        workRepository.recordFailure(item, failure, now, nextAttemptAt);
    }
}
