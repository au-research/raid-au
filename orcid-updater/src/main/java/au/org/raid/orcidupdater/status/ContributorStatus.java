package au.org.raid.orcidupdater.status;

/**
 * A contributor's status, per person. The RAiD API's existing values, so Member API integrators
 * see no change (decision recorded in the per-RA ORCID updater ADR), plus MISMATCHED_ID.
 * AUTHENTICATION_FAILED is not used.
 */
public enum ContributorStatus {
    AUTHENTICATED,
    AWAITING_AUTHENTICATION,
    AUTHENTICATION_REVOKED,
    /**
     * The researcher signed in from this iD's invitation as a different iD, and the invited email
     * address could not be confirmed on their ORCID record. The RAiD keeps this iD until the minter
     * puts the signed-in one on it or the hold lapses.
     */
    MISMATCHED_ID,
    UNAUTHENTICATED
}
