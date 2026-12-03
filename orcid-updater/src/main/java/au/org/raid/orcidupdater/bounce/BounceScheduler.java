package au.org.raid.orcidupdater.bounce;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Polls the bounce mailbox on every instance, when one is configured and background work is on.
 * Tests that call {@link BounceMailbox} themselves turn background work off.
 */
@Slf4j
@Configuration
@EnableScheduling
@ConditionalOnExpression("'${orcid-updater.work.enabled:true}' == 'true' "
        + "and '${orcid-updater.bounce.imap-host:}'.trim() != ''")
@RequiredArgsConstructor
public class BounceScheduler {
    private final BounceMailbox mailbox;

    @Scheduled(fixedDelayString = "${orcid-updater.bounce.poll-interval:5m}",
            initialDelayString = "${orcid-updater.bounce.poll-interval:5m}")
    public void poll() {
        try {
            final var handled = mailbox.poll();
            if (handled > 0) {
                log.info("Bounce mailbox: {} bounced invitation emails handled", handled);
            }
        } catch (final Exception e) {
            // the mailbox can't be reached or the login was refused; bounces wait until it can
            log.error("Bounce mailbox could not be read: {}", e.toString());
        }
    }
}
