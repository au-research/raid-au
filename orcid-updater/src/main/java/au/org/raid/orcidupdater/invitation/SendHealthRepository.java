package au.org.raid.orcidupdater.invitation;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * The run of invitation send service failures, shared by every instance, so the alert does not
 * depend on which instance did the work or on restarts.
 */
@Repository
@RequiredArgsConstructor
public class SendHealthRepository {
    private final JdbcClient jdbcClient;

    public record Snapshot(int consecutiveFailures, String lastFailure, Instant lastFailureAt) {
    }

    /** @return the run of failures including this one */
    public int recordFailure(final String failure, final Instant now) {
        return jdbcClient.sql("""
                        UPDATE invitation_send_health
                        SET consecutive_failures = consecutive_failures + 1, last_failure = :failure,
                            last_failure_at = :now
                        RETURNING consecutive_failures
                        """)
                .param("failure", failure)
                .param("now", utc(now))
                .query(Integer.class)
                .single();
    }

    /** Ends any run of failures. @return how long the run was */
    public int recordSuccess(final Instant now) {
        return jdbcClient.sql("""
                        UPDATE invitation_send_health health
                        SET consecutive_failures = 0, last_success_at = :now
                        FROM (SELECT consecutive_failures FROM invitation_send_health FOR UPDATE) before
                        RETURNING before.consecutive_failures
                        """)
                .param("now", utc(now))
                .query(Integer.class)
                .single();
    }

    public Snapshot read() {
        return jdbcClient.sql("SELECT consecutive_failures, last_failure, last_failure_at FROM invitation_send_health")
                .query((rs, row) -> {
                    final var lastFailureAt = rs.getObject("last_failure_at", OffsetDateTime.class);
                    return new Snapshot(rs.getInt("consecutive_failures"), rs.getString("last_failure"),
                            lastFailureAt == null ? null : lastFailureAt.toInstant());
                })
                .single();
    }

    private static OffsetDateTime utc(final Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
