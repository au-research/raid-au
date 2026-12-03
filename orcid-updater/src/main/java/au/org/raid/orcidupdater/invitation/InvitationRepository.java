package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.raidapi.RaidSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class InvitationRepository {
    private static final String SELECT_INVITATION = """
            SELECT id, orcid_id, raid_handle, raid_title, service_point_name, expires_at, used_at FROM invitation""";
    private final JdbcClient jdbcClient;

    /**
     * Serialises invitation registration per ORCID iD until the transaction ends, so two saves at
     * the same moment can't both find nothing pending and send two emails.
     */
    public void lockOrcidId(final String orcidId) {
        jdbcClient.sql("SELECT pg_advisory_xact_lock(hashtextextended(:orcidId, 0))")
                .param("orcidId", orcidId)
                .query()
                .singleValue();
    }

    /**
     * The newest unused, unexpired invitation for this iD, sent or still waiting to be sent. One
     * whose email could not be sent is not pending.
     */
    public Optional<Pending> findPending(final String orcidId, final Instant now) {
        return jdbcClient.sql("""
                        SELECT expires_at, sent_at IS NOT NULL AS sent FROM invitation
                        WHERE orcid_id = :orcidId AND used_at IS NULL AND send_failed_at IS NULL
                          AND expires_at > :now
                        ORDER BY expires_at DESC
                        LIMIT 1
                        """)
                .param("orcidId", orcidId)
                .param("now", utc(now))
                .query((rs, row) -> new Pending(rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                        rs.getBoolean("sent")))
                .optional();
    }

    /**
     * A pending invitation. Until the email is sent, {@code expiresAt} is only an upper bound: the
     * expiry is reset to run from the send.
     */
    public record Pending(Instant expiresAt, boolean sent) {
    }

    /**
     * The iD the researcher most recently signed in as from an invitation sent to {@code typedOrcidId},
     * when that was a different iD.
     */
    public Optional<String> findOtherAuthenticatedOrcidId(final String typedOrcidId) {
        return jdbcClient.sql("""
                        SELECT authenticated_orcid_id FROM invitation
                        WHERE orcid_id = :orcidId AND used_at IS NOT NULL AND authenticated_orcid_id <> orcid_id
                        ORDER BY used_at DESC
                        LIMIT 1
                        """)
                .param("orcidId", typedOrcidId)
                .query(String.class)
                .optional();
    }

    /**
     * The iDs to swap on this invitation's RAiD: the one the minter typed and the one the
     * researcher signed in as. Empty when the invitation is gone, unused, or used as the typed iD.
     */
    public Optional<IdReplacement> findIdReplacement(final UUID id) {
        return jdbcClient.sql("""
                        SELECT orcid_id, authenticated_orcid_id, raid_handle FROM invitation
                        WHERE id = :id AND used_at IS NOT NULL AND authenticated_orcid_id <> orcid_id
                        """)
                .param("id", id)
                .query((rs, row) -> new IdReplacement(rs.getString("orcid_id"),
                        rs.getString("authenticated_orcid_id"), rs.getString("raid_handle")))
                .optional();
    }

    public record IdReplacement(String typedOrcidId, String authenticatedOrcidId, String raidHandle) {
    }

    /**
     * Stores an invitation whose email has not been sent yet: no link token, the address
     * encrypted, and {@code provisionalExpiry} as an upper bound until the send resets it.
     */
    public void insertWaiting(final UUID id, final String orcidId, final RaidSummary raid,
                              final byte[] emailEncrypted, final Instant createdAt, final Instant provisionalExpiry) {
        jdbcClient.sql("""
                        INSERT INTO invitation (id, token_hash, orcid_id, raid_handle, raid_title, service_point_name,
                                                raid_url, raid_open, email_encrypted, created_at, expires_at, sent_at)
                        VALUES (:id, NULL, :orcidId, :raidHandle, :raidTitle, :servicePointName,
                                :raidUrl, :raidOpen, :emailEncrypted, :createdAt, :expiresAt, NULL)
                        """)
                .param("id", id)
                .param("orcidId", orcidId)
                .param("raidHandle", raid.handle())
                .param("raidTitle", raid.title())
                .param("servicePointName", raid.servicePointName())
                .param("raidUrl", raid.raidUrl())
                .param("raidOpen", raid.open())
                .param("emailEncrypted", emailEncrypted)
                .param("createdAt", utc(createdAt))
                .param("expiresAt", utc(provisionalExpiry))
                .update();
    }

    /** An invitation still waiting for its email to be sent; empty once sent, failed, used or expired. */
    public Optional<Waiting> findWaiting(final UUID id, final Instant now) {
        return jdbcClient.sql("""
                        SELECT id, orcid_id, raid_handle, raid_title, service_point_name, raid_url, raid_open,
                               email_encrypted, created_at
                        FROM invitation
                        WHERE id = :id AND sent_at IS NULL AND used_at IS NULL AND send_failed_at IS NULL
                          AND email_encrypted IS NOT NULL AND expires_at > :now
                        """)
                .param("id", id)
                .param("now", utc(now))
                .query((rs, row) -> new Waiting(rs.getObject("id", UUID.class), rs.getString("orcid_id"),
                        rs.getString("raid_handle"), rs.getString("raid_title"), rs.getString("service_point_name"),
                        rs.getString("raid_url"), rs.getBoolean("raid_open"), rs.getBytes("email_encrypted"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /** Never prints the encrypted address. */
    public record Waiting(UUID id, String orcidId, String raidHandle, String raidTitle, String servicePointName,
                          String raidUrl, boolean raidOpen, byte[] emailEncrypted, Instant createdAt) {
        @Override
        public String toString() {
            return "Waiting[id=%s, raidHandle=%s]".formatted(id, raidHandle);
        }
    }

    /**
     * Records the send: issues the link token, deletes the encrypted address and starts the
     * expiry. False if it was already sent, so two workers can't both send it.
     */
    public boolean markSent(final UUID id, final byte[] tokenHash, final Instant sentAt, final Instant expiresAt,
                            final boolean titleLinked) {
        return jdbcClient.sql("""
                        UPDATE invitation
                        SET token_hash = :tokenHash, sent_at = :sentAt, expires_at = :expiresAt,
                            title_linked = :titleLinked, email_encrypted = NULL
                        WHERE id = :id AND sent_at IS NULL
                        """)
                .param("id", id)
                .param("tokenHash", tokenHash)
                .param("sentAt", utc(sentAt))
                .param("expiresAt", utc(expiresAt))
                .param("titleLinked", titleLinked)
                .update() == 1;
    }

    /**
     * The email could not be sent and won't be tried again: deletes the encrypted address.
     * False if it was sent or given up on meanwhile.
     */
    public boolean markSendFailed(final UUID id, final Instant failedAt) {
        return jdbcClient.sql("""
                        UPDATE invitation SET send_failed_at = :failedAt, email_encrypted = NULL
                        WHERE id = :id AND sent_at IS NULL AND send_failed_at IS NULL
                        """)
                .param("id", id)
                .param("failedAt", utc(failedAt))
                .update() == 1;
    }

    /**
     * The sent email bounced: the invitation fails and its link stops working (it expires now).
     * Empty if the invitation is unknown, not sent, already used, or already ended by a failure or
     * an expiry the worker has already handled.
     *
     * @return the invitation's ORCID iD, whose status must be set again
     */
    public Optional<String> markBounced(final UUID id, final Instant bouncedAt) {
        return jdbcClient.sql("""
                        UPDATE invitation
                        SET send_failed_at = :bouncedAt, expires_at = LEAST(expires_at, :bouncedAt),
                            expiry_queued_at = :bouncedAt
                        WHERE id = :id AND sent_at IS NOT NULL AND used_at IS NULL AND send_failed_at IS NULL
                            AND expiry_queued_at IS NULL
                        RETURNING orcid_id
                        """)
                .param("id", id)
                .param("bouncedAt", utc(bouncedAt))
                .query(String.class)
                .optional();
    }

    /**
     * Whether the newest invitation for this iD is one whose email could not be sent, so the
     * contributor's status is AUTHENTICATION_FAILED until they are invited again.
     */
    public boolean newestSendFailed(final String orcidId) {
        return jdbcClient.sql("""
                        SELECT send_failed_at IS NOT NULL FROM invitation
                        WHERE orcid_id = :orcidId
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("orcidId", orcidId)
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }

    public Optional<Invitation> findByTokenHash(final byte[] tokenHash) {
        return jdbcClient.sql(SELECT_INVITATION + " WHERE token_hash = :tokenHash")
                .param("tokenHash", tokenHash)
                .query(InvitationRepository::invitation)
                .optional();
    }

    public Optional<Invitation> findById(final UUID id) {
        return jdbcClient.sql(SELECT_INVITATION + " WHERE id = :id")
                .param("id", id)
                .query(InvitationRepository::invitation)
                .optional();
    }

    /**
     * Uses up the invitation and records the iD ORCID returned. False if it was already used, so
     * one link can't authenticate twice even if two callbacks race.
     */
    public boolean markUsed(final UUID id, final String authenticatedOrcidId, final Instant usedAt) {
        return jdbcClient.sql("""
                        UPDATE invitation SET used_at = :usedAt, authenticated_orcid_id = :authenticatedOrcidId
                        WHERE id = :id AND used_at IS NULL
                        """)
                .param("id", id)
                .param("authenticatedOrcidId", authenticatedOrcidId)
                .param("usedAt", utc(usedAt))
                .update() == 1;
    }

    /**
     * Deletes every invitation sent to this iD or used to sign in as it, with any sign-in in
     * progress from them (RAID-1006). @return the iDs those invitations were sent to
     */
    public List<String> deleteForOrcidId(final String orcidId) {
        return jdbcClient.sql("""
                        DELETE FROM invitation WHERE orcid_id = :orcidId OR authenticated_orcid_id = :orcidId
                        RETURNING orcid_id
                        """)
                .param("orcidId", orcidId)
                .query(String.class)
                .list();
    }

    private static Invitation invitation(final ResultSet rs, final int row) throws SQLException {
        final var usedAt = rs.getObject("used_at", OffsetDateTime.class);
        return new Invitation(rs.getObject("id", UUID.class), rs.getString("orcid_id"), rs.getString("raid_handle"),
                rs.getString("raid_title"), rs.getString("service_point_name"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                usedAt == null ? null : usedAt.toInstant());
    }

    private static OffsetDateTime utc(final Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
