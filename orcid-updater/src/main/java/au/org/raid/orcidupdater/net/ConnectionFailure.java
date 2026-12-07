package au.org.raid.orcidupdater.net;

import au.org.raid.orcidupdater.orcid.OrcidIdRedactor;
import org.springframework.core.NestedExceptionUtils;

/**
 * Describes why an outbound HTTP call got no response, for the log: the most specific cause's type
 * and message, such as "SocketException: Connection reset" or "UnknownHostException:
 * sandbox.orcid.org". A connection error's message holds the host, URL or network error, never the
 * request body, so client secrets, tokens and codes sent in the body can't appear in it. ORCID iDs
 * are still redacted, because a URL can contain one.
 */
public final class ConnectionFailure {
    static final int MAX_MESSAGE_LENGTH = 200;

    private ConnectionFailure() {
    }

    /** @return the type and message of the deepest cause of the failure */
    public static String describe(final Throwable failure) {
        final var cause = NestedExceptionUtils.getMostSpecificCause(failure);
        final var type = cause.getClass().getSimpleName();
        final var message = OrcidIdRedactor.redact(cause.getMessage());
        if (message == null || message.isBlank()) {
            return type;
        }
        final var shortened = message.length() > MAX_MESSAGE_LENGTH
                ? message.substring(0, MAX_MESSAGE_LENGTH) + "..."
                : message;
        return type + ": " + shortened;
    }
}
