package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * Counts invitation send outcomes and alerts operators when the service keeps failing, rather
 * than on one-off failures. A service failure is the mail server unreachable, refusing the
 * updater's credentials or the message, or a landing page not live within the wait limit.
 * A rejected address is the recipient's problem and neither starts nor ends a run.
 * The alert is an error log line, health DOWN ({@link SendHealthIndicator}) and the
 * {@value #CONSECUTIVE_FAILURES} gauge. It never carries an address.
 */
@Slf4j
@Component
public class SendHealthMonitor {
    static final String SENDS = "orcid.updater.invitation.sends";
    static final String CONSECUTIVE_FAILURES = "orcid.updater.invitation.send.consecutive.failures";

    /** What happened to one send attempt. */
    public enum Outcome {
        SENT, SENT_AFTER_WAIT_LIMIT, ADDRESS_REJECTED, SERVICE_FAILURE, BOUNCED, BOUNCED_ON_POLICY;

        String tag() {
            return name().toLowerCase();
        }
    }

    private final SendHealthRepository repository;
    private final OrcidUpdaterProperties properties;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public SendHealthMonitor(final SendHealthRepository repository, final OrcidUpdaterProperties properties,
                             final MeterRegistry meterRegistry, final Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        Gauge.builder(CONSECUTIVE_FAILURES, this, SendHealthMonitor::consecutiveFailures)
                .description("Invitation send service failures in a row, across every instance")
                .register(meterRegistry);
        // every outcome from the start, so alert rules see a series before the first send
        for (final var outcome : Outcome.values()) {
            counter(outcome);
        }
    }

    /** The mail server accepted the email, with the landing page live or not needed. */
    public void sent() {
        count(Outcome.SENT);
        final var run = repository.recordSuccess(clock.instant());
        if (run >= threshold()) {
            log.info("Invitation emails are being sent again, after {} service failures in a row", run);
        }
    }

    /** The mail server permanently rejected the address. Not a service failure. */
    public void addressRejected() {
        count(Outcome.ADDRESS_REJECTED);
    }

    /** A sent email bounced because of the address. Not a service failure, like a rejected address. */
    public void bounced() {
        count(Outcome.BOUNCED);
    }

    /**
     * A sent email bounced for security or policy reasons (5.7.x), such as SPF, DKIM or DMARC
     * failing: the RA's mail setup, so it counts as a service failure.
     */
    public void bouncedOnPolicy(final String failure) {
        count(Outcome.BOUNCED_ON_POLICY);
        recordFailure(failure);
    }

    /** The email was sent, but only after the landing page wait limit: counts as a service failure. */
    public void sentAfterWaitLimit(final String failure) {
        count(Outcome.SENT_AFTER_WAIT_LIMIT);
        recordFailure(failure);
    }

    /** The email could not be sent through no fault of the address. */
    public void serviceFailure(final String failure) {
        count(Outcome.SERVICE_FAILURE);
        recordFailure(failure);
    }

    public boolean isAlerting(final SendHealthRepository.Snapshot snapshot) {
        return snapshot.consecutiveFailures() >= threshold();
    }

    public int threshold() {
        return properties.getInvitation().getAlertThreshold();
    }

    private void recordFailure(final String failure) {
        final var run = repository.recordFailure(failure, clock.instant());
        if (run == threshold()) {
            log.error("Invitation emails are failing: {} service failures in a row, the last: {}", run, failure);
        } else if (run > threshold()) {
            log.error("Invitation emails are still failing ({} in a row): {}", run, failure);
        }
    }

    private void count(final Outcome outcome) {
        counter(outcome).increment();
    }

    private Counter counter(final Outcome outcome) {
        return Counter.builder(SENDS).tag("outcome", outcome.tag())
                .description("Invitation send attempts by outcome")
                .register(meterRegistry);
    }

    private double consecutiveFailures() {
        try {
            return repository.read().consecutiveFailures();
        } catch (final RuntimeException e) {
            return Double.NaN;
        }
    }
}
