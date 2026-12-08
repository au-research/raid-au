package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.crypto.EmailCipher;
import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.crypto.InvitationLinkToken;
import au.org.raid.orcidupdater.crypto.InvitationMessageId;
import au.org.raid.orcidupdater.crypto.LinkCipher;
import au.org.raid.orcidupdater.work.WorkQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Sends a waiting invitation's email, once the RAiD's landing page is live so the title can link
 * to it. After the configured wait limit the email is sent with the title as plain text, and an
 * embargoed RAiD's email is sent at once, because its landing page does not show the title.
 * The expiry starts when the email is sent.
 * <p>
 * A rejected address, or a stored address that can't be decrypted, ends the invitation: the
 * contributor's status becomes AUTHENTICATION_FAILED. Any other failure to send is a service
 * failure: the email is tried again until the invitation expires, and operators are alerted if
 * failures keep happening ({@link SendHealthMonitor}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InvitationSendService {
    private final InvitationRepository invitationRepository;
    private final LandingPageChecker landingPageChecker;
    private final InvitationEmailSender emailSender;
    private final EmailCipher emailCipher;
    private final EmailHasher emailHasher;
    private final LinkCipher linkCipher;
    private final InvitationMessageId messageId;
    private final WorkQueue workQueue;
    private final SendHealthMonitor sendHealth;
    private final OrcidUpdaterProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /**
     * @return when to try again, if the landing page is not live yet or the mail server could not
     * take the email; empty when the work is done (sent, failed for good, or nothing left to send)
     */
    public Optional<Instant> sendWhenReady(final UUID invitationId) {
        final var now = clock.instant();
        final var found = invitationRepository.findWaiting(invitationId, now);
        if (found.isEmpty()) {
            log.info("Invitation {} has nothing waiting to be sent", invitationId);
            return Optional.empty();
        }
        final var waiting = found.get();

        final var email = emailCipher.decrypt(waiting.emailEncrypted(), invitationId);
        if (email.isEmpty()) {
            // a changed link-encryption-key: retrying can't help
            final var failure = "Invitation %s on %s: the stored address could not be decrypted; email not sent"
                    .formatted(invitationId, waiting.raidHandle());
            log.error(failure);
            fail(waiting, now);
            sendHealth.serviceFailure(failure);
            return Optional.empty();
        }

        final var settings = properties.getInvitation().getLandingPage();
        final String landingPageUrl;
        String waitLimitFailure = null;
        if (!waiting.raidOpen()) {
            landingPageUrl = null;
            log.info("Invitation {}: RAiD {} is not open access; sending without waiting for its landing page",
                    invitationId, waiting.raidHandle());
        } else if (!landingPageChecker.allows(waiting.raidUrl())) {
            landingPageUrl = null;
            log.warn("Invitation {}: RAiD {} has URL {} outside the landing page base {}; not requested",
                    invitationId, waiting.raidHandle(), waiting.raidUrl(), settings.getBaseUrl());
        } else if (landingPageChecker.isLive(waiting.raidUrl(), waiting.raidHandle())) {
            landingPageUrl = waiting.raidUrl();
        } else {
            final var deadline = waiting.createdAt().plus(settings.getWaitLimit());
            if (now.isBefore(deadline)) {
                final var next = now.plus(settings.getCheckInterval());
                return Optional.of(next.isAfter(deadline) ? deadline : next);
            }
            landingPageUrl = null;
            waitLimitFailure = ("Invitation %s: landing page for %s not live after %s; "
                    + "sending with the title as plain text")
                    .formatted(invitationId, waiting.raidHandle(), settings.getWaitLimit());
            log.warn(waitLimitFailure);
        }

        final boolean sent;
        try {
            sent = send(waiting, email.get(), landingPageUrl, now);
        } catch (final EmailAddressRejectedException e) {
            log.warn("Invitation {}: {}; not tried again", invitationId, e.getMessage());
            fail(waiting, now);
            sendHealth.addressRejected();
            return Optional.empty();
        } catch (final EmailDeliveryException e) {
            final var retryAt = now.plus(properties.getInvitation().getSendRetryInterval());
            log.warn("Invitation {}: {}; trying again at {}", invitationId, e.getMessage(), retryAt);
            sendHealth.serviceFailure(e.getMessage());
            return Optional.of(retryAt);
        }

        if (sent) {
            if (waitLimitFailure == null) {
                sendHealth.sent();
            } else {
                sendHealth.sentAfterWaitLimit(waitLimitFailure);
            }
        }
        return Optional.empty();
    }

    /** @return false if another worker had already sent it */
    private boolean send(final InvitationRepository.Waiting waiting, final String email, final String landingPageUrl,
                         final Instant now) {
        final var token = InvitationLinkToken.issue(emailHasher.hash(email), linkCipher);
        final var expiresAt = now.plus(properties.getInvitation().getExpiry());

        // the email is sent inside the transaction, so a failed send leaves the invitation waiting
        return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            if (!invitationRepository.markSent(waiting.id(), token.lookupHash(), now, expiresAt,
                    landingPageUrl != null)) {
                log.info("Invitation {} was already sent", waiting.id());
                return false;
            }
            final var link = properties.appUrl("/invitations/" + token.encode());
            emailSender.send(email, new InvitationEmailSender.Content(waiting.raidHandle(), waiting.raidTitle(),
                    waiting.servicePointName(), landingPageUrl, link, expiresAt), messageId.create(waiting.id()));
            log.info("Invitation {} sent on {}, expires {}, title {}", waiting.id(), waiting.raidHandle(), expiresAt,
                    landingPageUrl == null ? "as plain text" : "linked");
            return true;
        }));
    }

    /** Gives up on the invitation; the contributor's status becomes AUTHENTICATION_FAILED. */
    private void fail(final InvitationRepository.Waiting waiting, final Instant now) {
        transactionTemplate.executeWithoutResult(status -> {
            if (invitationRepository.markSendFailed(waiting.id(), now)) {
                workQueue.requestStatus(waiting.orcidId());
            }
        });
    }
}
