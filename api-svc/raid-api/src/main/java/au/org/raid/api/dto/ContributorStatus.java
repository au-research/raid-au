package au.org.raid.api.dto;

public enum ContributorStatus {
    AUTHENTICATED,
    UNAUTHENTICATED,
    AWAITING_AUTHENTICATION,
    AUTHENTICATION_FAILED,
    AUTHENTICATION_REVOKED,
    /**
     * Set by the registration agency's ORCID updater: a researcher signed in from this iD's
     * invitation as a different iD, and the invited email address could not be confirmed on their
     * ORCID record. The minter decides whether to put the signed-in iD on the RAiD.
     */
    MISMATCHED_ID
}
