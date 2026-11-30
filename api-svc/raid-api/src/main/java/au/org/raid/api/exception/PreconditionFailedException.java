package au.org.raid.api.exception;

/** The RAiD is no longer at the version the client named in If-Match. */
public class PreconditionFailedException extends RaidApiException {
    private final String handle;

    public PreconditionFailedException(final String handle) {
        super();
        this.handle = handle;
    }

    @Override
    public String getTitle() {
        return "Precondition failed";
    }

    @Override
    public int getStatus() {
        return 412;
    }

    @Override
    public String getDetail() {
        return "RAiD %s is no longer at the version given in If-Match. Read it again and reapply the change."
                .formatted(handle);
    }
}
