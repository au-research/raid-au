package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.crypto.InvitationLinkToken;
import au.org.raid.orcidupdater.crypto.LinkCipher;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import au.org.raid.orcidupdater.researcher.ResearcherRepository;
import au.org.raid.orcidupdater.status.ContributorStatus;
import au.org.raid.orcidupdater.work.WorkQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/**
 * Registers an invitation for a contributor (contract operation registerInvitation). The email
 * address is used to send the invitation and to compute its fingerprint, and is never stored or
 * logged.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvitationService {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int TOKEN_HASH_BYTES = 32;

    private final RaidApiClient raidApiClient;
    private final InvitationRepository invitationRepository;
    private final ResearcherRepository researcherRepository;
    private final InvitationEmailSender emailSender;
    private final EmailHasher emailHasher;
    private final LinkCipher linkCipher;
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

        // the email is sent inside the transaction, so a failed send rolls the invitation back
        return transactionTemplate.execute(status -> {
            invitationRepository.lockOrcidId(request.contributorId());

            final var now = clock.instant();
            final var remembered = researcherRepository.findOrcidIdByConsentedEmailHash(emailHash);
            if (remembered.isPresent()) {
                final var rememberedId = remembered.get();
                if (rememberedId.equals(request.contributorId())) {
                    log.info("Invitation on {} matched a researcher who chose Remember me; no email sent",
                            request.handle());
                    // the researcher is already authenticated, so the RAiD can be written straight away
                    workQueue.requestRaidSync(request.handle());
                } else {
                    // The researcher proved this address is theirs when they signed in from an earlier
                    // invitation sent to it, so the typed iD is replaced as after a confirmed sign-in.
                    // The invitation is recorded already used, so the replacement has its iDs.
                    final var id = UUID.randomUUID();
                    final var randomTokenHash = new byte[TOKEN_HASH_BYTES];
                    SECURE_RANDOM.nextBytes(randomTokenHash);
                    invitationRepository.insertUsed(id, randomTokenHash, request.contributorId(), rememberedId, raid, now);
                    workQueue.requestIdReplacement(id);
                    workQueue.requestStatus(request.contributorId());
                    log.info("Invitation {} on {} matched a researcher who chose Remember me under a different iD; "
                            + "typed iD queued for replacement, no email sent", id, request.handle());
                }
                return new InvitationResponse(rememberedId, ContributorStatus.AUTHENTICATED, false, null);
            }

            final var pending = invitationRepository.findPendingExpiry(request.contributorId(), now);
            if (pending.isPresent()) {
                log.info("Invitation on {} already pending until {}; no email sent",
                        request.handle(), pending.get());
                return new InvitationResponse(request.contributorId(), ContributorStatus.AWAITING_AUTHENTICATION,
                        false, pending.get());
            }

            final var token = InvitationLinkToken.issue(emailHash, linkCipher);
            final var id = UUID.randomUUID();
            final var expiresAt = now.plus(properties.getInvitation().getExpiry());
            invitationRepository.insert(id, token.lookupHash(), request.contributorId(), raid, now, expiresAt);
            workQueue.requestStatus(request.contributorId());

            final var link = properties.appUrl("/invitations/" + token.encode());
            emailSender.send(request.email(), raid, link, expiresAt);

            log.info("Invitation {} sent on {}, expires {}", id, request.handle(), expiresAt);
            return new InvitationResponse(request.contributorId(), ContributorStatus.AWAITING_AUTHENTICATION,
                    true, expiresAt);
        });
    }
}
