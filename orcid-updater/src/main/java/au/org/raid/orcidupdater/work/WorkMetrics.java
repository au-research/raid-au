package au.org.raid.orcidupdater.work;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.orcid.OrcidEntryRepository;
import au.org.raid.orcidupdater.work.WorkRepository.Kind;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.function.LongSupplier;

/**
 * Meters for the background work. The gauges are read from the database when scraped, so every
 * instance reports the same figures, they survive restarts, and they keep reporting when the
 * worker itself has stopped. Tags are limited to the work kind: never an iD, address or handle.
 */
@Component
public class WorkMetrics {
    static final String FAILED = "orcid.updater.work.failed";
    static final String OVERDUE = "orcid.updater.work.overdue";
    static final String ORCID_WRITE_FAILED = "orcid.updater.orcid.write.failed";
    static final String POLL_FAILURES = "orcid.updater.work.poll.failures";

    private final WorkRepository workRepository;
    private final OrcidEntryRepository orcidEntryRepository;
    private final OrcidUpdaterProperties properties;
    private final Clock clock;
    private final Counter pollFailures;

    public WorkMetrics(final WorkRepository workRepository, final OrcidEntryRepository orcidEntryRepository,
                       final OrcidUpdaterProperties properties, final MeterRegistry meterRegistry,
                       final Clock clock) {
        this.workRepository = workRepository;
        this.orcidEntryRepository = orcidEntryRepository;
        this.properties = properties;
        this.clock = clock;
        for (final var kind : Kind.values()) {
            Gauge.builder(FAILED, () -> read(() -> workRepository.countFailed(kind)))
                    .tag("kind", kind.name())
                    .description("Work items that ran out of attempts and wait for operators")
                    .register(meterRegistry);
            Gauge.builder(OVERDUE, () -> read(() -> overdue(kind)))
                    .tag("kind", kind.name())
                    .description("Work items due longer ago than the overdue setting and not being worked on")
                    .register(meterRegistry);
        }
        Gauge.builder(ORCID_WRITE_FAILED, () -> read(orcidEntryRepository::countFailed))
                .description("ORCID entries whose last write failed")
                .register(meterRegistry);
        pollFailures = Counter.builder(POLL_FAILURES)
                .description("Work queue polls that failed, for example with the database down")
                .register(meterRegistry);
    }

    /** A poll of the queue failed as a whole; the next poll tries again. */
    void pollFailed() {
        pollFailures.increment();
    }

    private long overdue(final Kind kind) {
        final var now = clock.instant();
        return workRepository.countOverdue(kind, now, now.minus(properties.getWork().getOverdueAfter()));
    }

    /** NaN when the database can't be read: no data, rather than a reassuring zero. */
    private static double read(final LongSupplier count) {
        try {
            return count.getAsLong();
        } catch (final RuntimeException e) {
            return Double.NaN;
        }
    }
}
