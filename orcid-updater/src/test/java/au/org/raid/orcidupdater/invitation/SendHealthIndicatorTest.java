package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.support.TestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("SendHealthIndicator")
class SendHealthIndicatorTest {
    private static final Instant AT = Instant.parse("2026-12-02T01:00:00Z");

    private final SendHealthRepository repository = mock(SendHealthRepository.class);
    private final SendHealthIndicator indicator = new SendHealthIndicator(repository,
            new SendHealthMonitor(repository, TestProperties.complete(), new SimpleMeterRegistry(), Clock.systemUTC()));

    @Test
    @DisplayName("No failures: UP")
    void up() {
        when(repository.read()).thenReturn(new SendHealthRepository.Snapshot(0, null, null));

        final var health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("consecutiveFailures", 0).doesNotContainKey("lastFailure");
    }

    @Test
    @DisplayName("Below the threshold: still UP, with the last failure")
    void belowThreshold() {
        when(repository.read()).thenReturn(new SendHealthRepository.Snapshot(4, "SMTP 450 4.2.1", AT));

        final var health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("lastFailure", "SMTP 450 4.2.1");
    }

    @Test
    @DisplayName("At the threshold: DOWN, with the run, threshold and last failure")
    void down() {
        when(repository.read()).thenReturn(new SendHealthRepository.Snapshot(5, "mail server unreachable", AT));

        final var health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("consecutiveFailures", 5).containsEntry("alertThreshold", 5)
                .containsEntry("lastFailure", "mail server unreachable")
                .containsEntry("lastFailureAt", "2026-12-02T01:00:00Z");
    }
}
