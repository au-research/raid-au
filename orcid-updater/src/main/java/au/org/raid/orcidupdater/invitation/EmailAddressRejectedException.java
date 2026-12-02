package au.org.raid.orcidupdater.invitation;

/**
 * The mail server permanently rejected the invitation's address when the email was sent, so
 * trying again can't help. A recipient failure, not a service failure: operators are not alerted.
 * The message never contains the address.
 */
public class EmailAddressRejectedException extends RuntimeException {
    public EmailAddressRejectedException(final String message) {
        super(message);
    }
}
