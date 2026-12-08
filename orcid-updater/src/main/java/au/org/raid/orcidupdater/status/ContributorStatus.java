package au.org.raid.orcidupdater.status;

/**
 * A contributor's status, per person. The RAiD API's existing values, so Member API integrators
 * see no change. AUTHENTICATION_FAILED means the invitation email could not be sent.
 */
public enum ContributorStatus {
    AUTHENTICATED,
    AWAITING_AUTHENTICATION,
    AUTHENTICATION_FAILED,
    AUTHENTICATION_REVOKED,
    UNAUTHENTICATED
}
