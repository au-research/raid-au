package au.org.raid.orcidupdater.work;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.invitation.InvitationRepository.IdReplacement;
import au.org.raid.orcidupdater.orcid.OrcidMemberClient;
import au.org.raid.orcidupdater.raidapi.RaidApiUnavailableException;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient.PatchOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Replaces the iD the minter typed with the one ORCID returned when the researcher signed in.
 * Only the invitation's RAiD changes. The change is sent with the version it was made
 * from, so a concurrent edit is never overwritten: the RAiD is read again and the change reapplied.
 * iDs are kept out of the log; the RAiD handle and invitation id are enough to find the case.
 */
@Slf4j
@Component
public class IdReplacementService {
    /** Reads and patches before giving the item back to the queue to try again later. */
    static final int MAX_STALE_RETRIES = 3;
    static final String METRIC = "orcid.updater.id.replacements";

    public enum Outcome {
        REPLACED,
        /** The typed iD is no longer on the RAiD: someone removed or changed it first. */
        TYPED_ID_GONE,
        /** The RAiD API refused the change, most likely because the RAiD already lists the iD. */
        REJECTED,
        RAID_NOT_FOUND
    }

    private final InvitationRepository invitationRepository;
    private final RaidServiceClient raidServiceClient;
    private final WorkQueue workQueue;
    private final MeterRegistry meterRegistry;

    public IdReplacementService(final InvitationRepository invitationRepository,
                                final RaidServiceClient raidServiceClient, final WorkQueue workQueue,
                                final MeterRegistry meterRegistry) {
        this.invitationRepository = invitationRepository;
        this.raidServiceClient = raidServiceClient;
        this.workQueue = workQueue;
        this.meterRegistry = meterRegistry;
        // every outcome from the start, so alert rules see a series before the first replacement
        for (final var outcome : Outcome.values()) {
            counter(outcome);
        }
    }

    private Counter counter(final Outcome outcome) {
        return Counter.builder(METRIC).tag("outcome", outcome.name())
                .description("Typed iDs replaced with the signed-in iD, by outcome")
                .register(meterRegistry);
    }

    /**
     * Whatever the outcome, the signed-in iD's status is then pushed and the RAiD synced to ORCID:
     * after a rejection the RAiD already names that iD, so both still apply.
     *
     * @throws RaidApiUnavailableException the API failed, or the RAiD kept changing; try again later
     */
    void replace(final UUID invitationId) {
        final var found = invitationRepository.findIdReplacement(invitationId);
        if (found.isEmpty()) {
            log.info("Invitation {}: no iD to replace; the invitation was deleted", invitationId);
            return;
        }
        final var replacement = found.get();
        final var handle = replacement.raidHandle();
        final var outcome = apply(replacement);
        counter(outcome).increment();
        switch (outcome) {
            case REPLACED -> log.info("Invitation {}: typed iD replaced on RAiD {}", invitationId, handle);
            case TYPED_ID_GONE -> log.info("Invitation {}: typed iD no longer on RAiD {}; nothing replaced",
                    invitationId, handle);
            case REJECTED -> log.warn("Invitation {}: RAiD API refused to replace the typed iD on RAiD {}; "
                    + "it may already list the signed-in iD", invitationId, handle);
            case RAID_NOT_FOUND -> log.warn("Invitation {}: RAiD {} not found; nothing replaced", invitationId, handle);
        }
        workQueue.requestStatus(replacement.authenticatedOrcidId());
        workQueue.requestRaidSync(handle);
    }

    private Outcome apply(final IdReplacement replacement) {
        final var handle = replacement.raidHandle();
        for (var attempt = 1; attempt <= MAX_STALE_RETRIES; attempt++) {
            final var read = raidServiceClient.findRaidForUpdate(handle);
            if (read.isEmpty()) {
                return Outcome.RAID_NOT_FOUND;
            }
            final var contributors = read.get().raid().path("contributor");
            if (!contributors.isArray()) {
                return Outcome.TYPED_ID_GONE;
            }
            final var changed = (ArrayNode) contributors.deepCopy();
            if (!replaceId(changed, replacement.typedOrcidId(), replacement.authenticatedOrcidId())) {
                return Outcome.TYPED_ID_GONE;
            }
            final PatchOutcome patched = raidServiceClient.patchContributors(handle, changed, read.get().eTag());
            switch (patched) {
                case SAVED:
                    return Outcome.REPLACED;
                case REJECTED:
                    return Outcome.REJECTED;
                case NOT_FOUND:
                    return Outcome.RAID_NOT_FOUND;
                case STALE:
                    log.info("RAiD {} changed while replacing an iD; reading it again", handle);
                    break;
            }
        }
        throw new RaidApiUnavailableException("RAiD %s changed on each of %d attempts to replace an iD"
                .formatted(handle, MAX_STALE_RETRIES));
    }

    /**
     * Points each contributor with the typed iD at the signed-in one, keeping the RAiD's own
     * ORCID URL prefix. iDs are compared bare, so a prefix difference doesn't hide a match.
     *
     * @return whether any contributor had the typed iD
     */
    static boolean replaceId(final ArrayNode contributors, final String typedOrcidId, final String authenticatedOrcidId) {
        final var typed = OrcidMemberClient.bareId(typedOrcidId);
        final var authenticated = OrcidMemberClient.bareId(authenticatedOrcidId);
        var replaced = false;
        for (final JsonNode contributor : contributors) {
            final var id = contributor.path("id").asText(null);
            if (id != null && contributor instanceof ObjectNode node && OrcidMemberClient.bareId(id).equals(typed)) {
                node.put("id", id.substring(0, id.length() - typed.length()) + authenticated);
                replaced = true;
            }
        }
        return replaced;
    }
}
