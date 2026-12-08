package au.org.raid.orcidupdater.invitation;

/**
 * The invitation email could not be sent for a reason that is not the address: the mail server
 * is unreachable, refuses the updater's credentials or refuses the message for now. A service
 * failure, so the email is tried again. The message never contains the address.
 */
public class EmailDeliveryException extends RuntimeException {
    public EmailDeliveryException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
