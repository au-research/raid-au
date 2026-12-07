package au.org.raid.orcidupdater.hold;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Shows a minter the sign-ins held on a RAiD they can edit: a researcher signed in from an
 * invitation as a different iD, and the invited email address could not be confirmed on their
 * ORCID record. The minter accepts one by putting the signed-in iD on the RAiD with the editor,
 * or sends a new invitation. Only a minter who can edit the RAiD sees the signed-in iD; it never
 * goes on the RAiD itself.
 */
@Service
@RequiredArgsConstructor
public class HeldSignInService {
    private final RaidApiClient raidApiClient;
    private final InvitationRepository invitationRepository;
    private final Clock clock;

    /** Contract schema HeldSignIn. */
    public record HeldSignIn(String contributorId, String signedInId, Instant signedInAt, Instant expiresAt) {
    }

    /**
     * @throws au.org.raid.orcidupdater.raidapi.RaidNotFoundException       the RAiD API has no such RAiD
     * @throws au.org.raid.orcidupdater.raidapi.MinterNotPermittedException  the minter can't edit it
     * @throws au.org.raid.orcidupdater.raidapi.RaidApiUnavailableException  the RAiD API failed
     */
    public List<HeldSignIn> find(final String handle, final String minterToken) {
        raidApiClient.requireEditable(handle, minterToken);
        return invitationRepository.findActiveHolds(handle, clock.instant()).stream()
                .map(hold -> new HeldSignIn(hold.typedOrcidId(), hold.signedInOrcidId(), hold.signedInAt(),
                        hold.holdExpiresAt()))
                .toList();
    }
}
