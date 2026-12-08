package au.org.raid.orcidupdater.invitation;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * {@code invitationEmail} in {@code /actuator/health}: DOWN once invitation sending has failed
 * {@code alert-threshold} times in a row, until an email is accepted again. Not part of the
 * liveness or readiness probes, so a mail outage does not get the updater restarted or taken
 * out of service.
 */
@Component("invitationEmail")
@RequiredArgsConstructor
public class SendHealthIndicator implements HealthIndicator {
    private final SendHealthRepository repository;
    private final SendHealthMonitor monitor;

    @Override
    public Health health() {
        final var snapshot = repository.read();
        final var health = monitor.isAlerting(snapshot) ? Health.down() : Health.up();
        health.withDetail("consecutiveFailures", snapshot.consecutiveFailures())
                .withDetail("alertThreshold", monitor.threshold());
        if (snapshot.lastFailureAt() != null) {
            health.withDetail("lastFailure", snapshot.lastFailure())
                    .withDetail("lastFailureAt", snapshot.lastFailureAt().toString());
        }
        return health.build();
    }
}
