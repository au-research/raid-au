package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.crypto.EmailCipher;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import au.org.raid.orcidupdater.researcher.ResearcherRepository;
import au.org.raid.orcidupdater.status.ContributorStatus;
import au.org.raid.orcidupdater.work.WorkQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.UUID;

/**
 * Registers an invitation for a contributor (RAID-975, contract operation registerInvitation).
 * The email is not sent here: a background worker sends it once the RAiD's landing page is live
 * ({@link InvitationSendService}). Until then the address is stored encrypted, and it is deleted
 * when the email is sent or the invitation expires. It is never logged.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvitationService {
    private final RaidApiClient raidApiClient;
    private final InvitationRepository invitationRepository;
    private final ResearcherRepository researcherRepository;
    private final EmailHasher emailHasher;
    private final EmailCipher emailCipher;
    private final OrcidUpdaterProperties properties;
    private final WorkQueue workQueue;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public InvitationResponse register(final InvitationRequest request, final String minterToken) {
        // outside the transaction: these are remote calls, and they hold no lock
        final var raid = raidApiClient.findEditableRaid(request.handle(), minterToken);
        if (!raid.contributorIds().contains(request.contributorId())) {
            throw new ContributorNotOnRaidException(request.contributorId(), request.handle());
        }

        final var emailHash = emailHasher.hash(request.email());

        return transactionTemplate.execute(status -> {
            invitationRepository.lockOrcidId(request.contributorId());

            final var remembered = researcherRepository.findOrcidIdByConsentedEmailHash(emailHash);
            if (remembered.isPresent()) {
                log.info("Invitation on {} matched a researcher who chose Remember me; no email sent",
                        request.handle());
                // the researcher is already authenticated, so the RAiD can be written straight away
                workQueue.requestRaidSync(request.handle());
                return new InvitationResponse(remembered.get(), ContributorStatus.AUTHENTICATED, false, null);
            }

            final var now = clock.instant();
            final var pending = invitationRepository.findPending(request.contributorId(), now);
            if (pending.isPresent()) {
                log.info("Invitation on {} already pending; no new email", request.handle());
                return new InvitationResponse(request.contributorId(), ContributorStatus.AWAITING_AUTHENTICATION,
                        false, pending.get().sent() ? pending.get().expiresAt() : null);
            }

            // the email waits for the landing page; the address is kept encrypted until it is sent
            final var id = UUID.randomUUID();
            final var invitation = properties.getInvitation();
            final var provisionalExpiry = now.plus(invitation.getLandingPage().getWaitLimit())
                    .plus(invitation.getExpiry());
            invitationRepository.insertWaiting(id, request.contributorId(), raid,
                    emailCipher.encrypt(request.email(), id), now, provisionalExpiry);
            workQueue.requestStatus(request.contributorId());
            workQueue.requestInvitationSend(id);

            log.info("Invitation {} queued on {}", id, request.handle());
            return new InvitationResponse(request.contributorId(), ContributorStatus.AWAITING_AUTHENTICATION,
                    true, null);
        });
    }
}
