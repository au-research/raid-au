package au.org.raid.orcidupdater;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.raidapi.RaidSummary;

import java.time.Instant;
import java.util.UUID;

/** Stores invitations for intTests through the same repository calls the updater makes. */
final class InvitationFixtures {
    private InvitationFixtures() {
    }

    /** An invitation whose email was sent at {@code sentAt}, with this link token hash. */
    static void insertSent(final InvitationRepository repository, final UUID id, final byte[] tokenHash,
                           final String orcidId, final RaidSummary raid, final Instant sentAt, final Instant expiresAt) {
        repository.insertWaiting(id, orcidId, raid, new byte[]{1}, sentAt, expiresAt);
        repository.markSent(id, tokenHash, sentAt, expiresAt, false);
    }
}
