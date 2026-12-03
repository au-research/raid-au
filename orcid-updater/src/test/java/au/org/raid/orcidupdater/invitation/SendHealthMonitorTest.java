package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.support.TestProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** When operators are alerted about invitation sending. */
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("SendHealthMonitor")
class SendHealthMonitorTest {
    private static final Instant NOW = Instant.parse("2026-12-02T01:00:00Z");

    private final SendHealthRepository repository = mock(SendHealthRepository.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final SendHealthMonitor monitor = new SendHealthMonitor(repository, TestProperties.complete(), meters,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private double count(final String outcome) {
        final var counter = meters.find(SendHealthMonitor.SENDS).tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("Meter names follow the updater's orcid.updater. prefix; operators' alert rules depend on them")
    void meterNames() {
        assertThat(SendHealthMonitor.SENDS).isEqualTo("orcid.updater.invitation.sends");
        assertThat(SendHealthMonitor.CONSECUTIVE_FAILURES)
                .isEqualTo("orcid.updater.invitation.send.consecutive.failures");
    }

    @Test
    @DisplayName("Every outcome is published at zero before the first send, so alert rules have a series")
    void outcomesRegisteredAtZero() {
        for (final var outcome : SendHealthMonitor.Outcome.values()) {
            final var counter = meters.find(SendHealthMonitor.SENDS).tag("outcome", outcome.tag()).counter();
            assertThat(counter).as(outcome.tag()).isNotNull();
            assertThat(counter.count()).isZero();
        }
        assertThat(meters.find(SendHealthMonitor.CONSECUTIVE_FAILURES).gauge()).isNotNull();
    }

    @Test
    @DisplayName("Fewer service failures in a row than the threshold (5): no alert")
    void belowThreshold(final CapturedOutput output) {
        when(repository.recordFailure(anyString(), any())).thenReturn(4);

        monitor.serviceFailure("mail server unreachable");

        verify(repository).recordFailure("mail server unreachable", NOW);
        assertThat(output.getAll()).doesNotContain("ERROR");
        assertThat(count("service_failure")).isEqualTo(1);
    }

    @Test
    @DisplayName("The fifth service failure in a row: an error naming the last failure")
    void reachesThreshold(final CapturedOutput output) {
        when(repository.recordFailure(anyString(), any())).thenReturn(5);

        monitor.serviceFailure("mail server unreachable");

        assertThat(output.getAll()).contains("ERROR", "5 service failures in a row", "mail server unreachable");
    }

    @Test
    @DisplayName("Each further failure is logged as an error too")
    void staysAlerting(final CapturedOutput output) {
        when(repository.recordFailure(anyString(), any())).thenReturn(6);

        monitor.serviceFailure("SMTP 450 4.2.1");

        assertThat(output.getAll()).contains("ERROR", "still failing (6 in a row)");
    }

    @Test
    @DisplayName("Sent after the landing page wait limit: the email went, but it counts as a service failure")
    void waitLimit() {
        when(repository.recordFailure(anyString(), any())).thenReturn(1);

        monitor.sentAfterWaitLimit("landing page not live");

        verify(repository).recordFailure("landing page not live", NOW);
        verify(repository, never()).recordSuccess(any());
        assertThat(count("sent_after_wait_limit")).isEqualTo(1);
    }

    @Test
    @DisplayName("Sent: ends the run, and says so when it had been alerting")
    void recovery(final CapturedOutput output) {
        when(repository.recordSuccess(NOW)).thenReturn(7);

        monitor.sent();

        assertThat(output.getAll()).contains("being sent again, after 7 service failures");
        assertThat(count("sent")).isEqualTo(1);
    }

    @Test
    @DisplayName("Address rejected: counted, but neither starts nor ends a run")
    void addressRejected() {
        monitor.addressRejected();

        verifyNoInteractions(repository);
        assertThat(count("address_rejected")).isEqualTo(1);
    }

    @Test
    @DisplayName("Bounced: counted, but neither starts nor ends a run, like a rejected address")
    void bounced() {
        monitor.bounced();

        verifyNoInteractions(repository);
        assertThat(count("bounced")).isEqualTo(1);
    }

    @Test
    @DisplayName("Bounced on policy grounds: counted, and adds to the run as a service failure")
    void bouncedOnPolicy() {
        when(repository.recordFailure(anyString(), any())).thenReturn(1);

        monitor.bouncedOnPolicy("bounced 5.7.26");

        verify(repository).recordFailure("bounced 5.7.26", NOW);
        assertThat(count("bounced_on_policy")).isEqualTo(1);
        assertThat(count("service_failure")).isZero();
    }

    @Test
    @DisplayName("The run is a gauge, read from the database; NaN when it can't be read")
    void gauge() {
        when(repository.read()).thenReturn(new SendHealthRepository.Snapshot(3, "x", NOW));
        assertThat(meters.get(SendHealthMonitor.CONSECUTIVE_FAILURES).gauge().value()).isEqualTo(3);

        when(repository.read()).thenThrow(new IllegalStateException("database down"));
        assertThat(meters.get(SendHealthMonitor.CONSECUTIVE_FAILURES).gauge().value()).isNaN();
    }
}
