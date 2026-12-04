package au.org.raid.orcidupdater.work;

import au.org.raid.orcidupdater.orcid.OrcidEntryRepository;
import au.org.raid.orcidupdater.support.TestProperties;
import au.org.raid.orcidupdater.work.WorkRepository.Kind;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The background work meters operators alert on. */
@DisplayName("WorkMetrics")
class WorkMetricsTest {
    private static final Instant NOW = Instant.parse("2026-12-04T01:00:00Z");

    private final WorkRepository workRepository = mock(WorkRepository.class);
    private final OrcidEntryRepository orcidEntryRepository = mock(OrcidEntryRepository.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final WorkMetrics metrics = new WorkMetrics(workRepository, orcidEntryRepository,
            TestProperties.complete(), meters, Clock.fixed(NOW, ZoneOffset.UTC));

    private double gauge(final String name, final Kind kind) {
        return meters.get(name).tag("kind", kind.name()).gauge().value();
    }

    @Test
    @DisplayName("Meter names follow the updater's orcid.updater. prefix; operators' alert rules depend on them")
    void meterNames() {
        assertThat(WorkMetrics.FAILED).isEqualTo("orcid.updater.work.failed");
        assertThat(WorkMetrics.OVERDUE).isEqualTo("orcid.updater.work.overdue");
        assertThat(WorkMetrics.ORCID_WRITE_FAILED).isEqualTo("orcid.updater.orcid.write.failed");
        assertThat(WorkMetrics.POLL_FAILURES).isEqualTo("orcid.updater.work.poll.failures");
    }

    @Test
    @DisplayName("Failed items are counted per kind, from the database")
    void failed() {
        when(workRepository.countFailed(Kind.STATUS)).thenReturn(2L);
        when(workRepository.countFailed(Kind.RAID_SYNC)).thenReturn(0L, 1L);

        assertThat(gauge(WorkMetrics.FAILED, Kind.STATUS)).isEqualTo(2);
        assertThat(gauge(WorkMetrics.FAILED, Kind.RAID_SYNC)).isZero();
        assertThat(gauge(WorkMetrics.FAILED, Kind.RAID_SYNC)).as("read again on each scrape").isEqualTo(1);
    }

    @Test
    @DisplayName("Overdue counts items due before now minus the overdue setting (default 10 minutes)")
    void overdue() {
        when(workRepository.countOverdue(Kind.INVITATION_SEND, NOW, NOW.minus(Duration.ofMinutes(10))))
                .thenReturn(3L);

        assertThat(gauge(WorkMetrics.OVERDUE, Kind.INVITATION_SEND)).isEqualTo(3);
        assertThat(gauge(WorkMetrics.OVERDUE, Kind.STATUS)).isZero();
    }

    @Test
    @DisplayName("Failed ORCID writes are counted from the entries")
    void orcidWriteFailed() {
        when(orcidEntryRepository.countFailed()).thenReturn(4L);

        assertThat(meters.get(WorkMetrics.ORCID_WRITE_FAILED).gauge().value()).isEqualTo(4);
    }

    @Test
    @DisplayName("Database unreadable: the gauges report no data (NaN), not a reassuring zero")
    void databaseDown() {
        final var down = new DataAccessResourceFailureException("database down");
        when(workRepository.countFailed(any())).thenThrow(down);
        when(workRepository.countOverdue(any(), any(), any())).thenThrow(down);
        when(orcidEntryRepository.countFailed()).thenThrow(down);

        assertThat(gauge(WorkMetrics.FAILED, Kind.STATUS)).isNaN();
        assertThat(gauge(WorkMetrics.OVERDUE, Kind.STATUS)).isNaN();
        assertThat(meters.get(WorkMetrics.ORCID_WRITE_FAILED).gauge().value()).isNaN();
    }

    @Test
    @DisplayName("Poll failures are counted, from zero")
    void pollFailures() {
        assertThat(meters.get(WorkMetrics.POLL_FAILURES).counter().count()).isZero();

        metrics.pollFailed();
        metrics.pollFailed();

        assertThat(meters.get(WorkMetrics.POLL_FAILURES).counter().count()).isEqualTo(2);
    }

    @Test
    @DisplayName("Every kind has both gauges, and kind is the only tag")
    void tags() {
        for (final var name : Set.of(WorkMetrics.FAILED, WorkMetrics.OVERDUE)) {
            final var kinds = meters.find(name).gauges().stream()
                    .peek(gauge -> assertThat(gauge.getId().getTags()).hasSize(1))
                    .map(gauge -> gauge.getId().getTag("kind"))
                    .collect(Collectors.toSet());
            assertThat(kinds).as(name).containsExactlyInAnyOrder("STATUS", "RAID_SYNC", "ID_REPLACEMENT",
                    "INVITATION_SEND");
        }
        assertThat(meters.get(WorkMetrics.ORCID_WRITE_FAILED).gauge().getId().getTags()).isEmpty();
    }
}
