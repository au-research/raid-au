package au.org.raid.orcidupdater.work;

import au.org.raid.orcidupdater.work.WorkRepository.Kind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.UUID;

/**
 * Asks the background worker to do something (RAID-1005). Called inside the caller's transaction
 * where there is one, so the request is stored only if the change that prompted it is.
 */
@Component
@RequiredArgsConstructor
public class WorkQueue {
    private final WorkRepository workRepository;
    private final Clock clock;

    /**
     * Something about this researcher's status may have changed. The worker works out the current
     * status itself, so a stale or repeated request never pushes a wrong status.
     */
    public void requestStatus(final String orcidId) {
        workRepository.request(Kind.STATUS, orcidId, clock.instant());
    }

    /** Bring this RAiD's ORCID entries in step with the RAiD. */
    public void requestRaidSync(final String handle) {
        workRepository.request(Kind.RAID_SYNC, handle, clock.instant());
    }

    /**
     * The researcher signed in from this invitation as a different iD from the one the minter
     * typed: replace the typed iD with theirs on the invitation's RAiD.
     */
    public void requestIdReplacement(final UUID invitationId) {
        workRepository.request(Kind.ID_REPLACEMENT, invitationId.toString(), clock.instant());
    }

    /** Send this invitation's email once the RAiD's landing page is live, or the wait runs out. */
    public void requestInvitationSend(final UUID invitationId) {
        workRepository.request(Kind.INVITATION_SEND, invitationId.toString(), clock.instant());
    }
}
