package au.org.raid.orcidupdater.bounce;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.invitation.SendHealthMonitor;
import au.org.raid.orcidupdater.work.WorkQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

/**
 * Acts on a permanent bounce of an invitation email. It ends the invitation as a rejected
 * address does while sending: the invitation fails, its link stops working and the contributor's
 * status becomes AUTHENTICATION_FAILED, so the minter can correct the address. A policy bounce
 * (5.7.x) also counts as a service failure, so operators are alerted if the RA's mail keeps being
 * refused.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BounceService {
    private final InvitationRepository invitationRepository;
    private final WorkQueue workQueue;
    private final SendHealthMonitor sendHealth;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /** @param report a {@link BounceReport.Kind#PERMANENT} report */
    public void handle(final BounceReport report) {
        final var invitationId = report.invitationId();
        final var orcidId = transactionTemplate.execute(status -> {
            final var bounced = invitationRepository.markBounced(invitationId, clock.instant());
            bounced.ifPresent(workQueue::requestStatus);
            return bounced.orElse(null);
        });
        if (orcidId == null) {
            // used, already failed or expired, or deleted at the researcher's request
            log.info("Invitation {}: bounce ({}) received after the invitation ended; nothing to do",
                    invitationId, report.status());
            return;
        }
        if (report.isPolicy()) {
            final var failure = ("Invitation %s: the email bounced on the recipient's mail server's security or "
                    + "policy grounds (%s); check the sender's SPF, DKIM and DMARC").formatted(invitationId,
                    report.status());
            log.warn(failure);
            sendHealth.bouncedOnPolicy(failure);
        } else {
            log.warn("Invitation {}: the email bounced ({}); the invitation has failed", invitationId,
                    report.status());
            sendHealth.bounced();
        }
    }
}
