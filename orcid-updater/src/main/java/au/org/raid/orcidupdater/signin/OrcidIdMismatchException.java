package au.org.raid.orcidupdater.signin;

/**
 * The researcher signed in as a different iD from the one the minter typed, and the invited email
 * address isn't a verified address visible on that iD's ORCID record. Nothing is stored, and the
 * invitation link still works.
 */
public class OrcidIdMismatchException extends RuntimeException {
    private final String orcidId;
    private final String typedOrcidId;

    public OrcidIdMismatchException(final String orcidId, final String typedOrcidId) {
        super("Signed in as a different iD from the one typed, invited email not confirmed");
        this.orcidId = orcidId;
        this.typedOrcidId = typedOrcidId;
    }

    /** The iD the researcher signed in as. */
    public String getOrcidId() {
        return orcidId;
    }

    /** The iD the minter typed. */
    public String getTypedOrcidId() {
        return typedOrcidId;
    }
}
