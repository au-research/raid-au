package au.org.raid.orcidupdater.status;

/**
 * A contributor's status, per person. The RAiD API's existing values, so Member API integrators
 * see no change (decision recorded in the per-RA ORCID updater ADR). AUTHENTICATION_FAILED is not used.
 */
public enum ContributorStatus {
    AUTHENTICATED,
    AWAITING_AUTHENTICATION,
    AUTHENTICATION_REVOKED,
    UNAUTHENTICATED
}
