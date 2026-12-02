package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.status.ContributorStatus;

import java.time.Instant;

/**
 * Body of the POST /invitations response.
 *
 * @param contributorId the iD the updater holds for this researcher; differs from the requested
 *                      iD when a "Remember me" match returns the researcher's authenticated iD
 * @param emailQueued   true when this request queued a new invitation email. The email is sent
 *                      once the RAiD's landing page is live, or after the configured wait.
 * @param expiresAt     when the pending invitation expires; null until its email has been sent
 */
public record InvitationResponse(String contributorId, ContributorStatus status, boolean emailQueued,
                                 Instant expiresAt) {
}
