package au.org.raid.orcidupdater.bounce;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.crypto.InvitationMessageId;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.search.FlagTerm;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Properties;

/**
 * Reads the bounce mailbox over IMAP. Each unread message is read once: a permanent bounce of an
 * invitation email is acted on and deleted; anything else is left, marked read, for operators.
 * A message that fails to be handled (e.g. the database is down) is marked unread again, so the
 * next poll retries it. Every instance may poll; handling a bounce twice changes nothing.
 * Nothing logged here contains an address.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BounceMailbox {
    static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final OrcidUpdaterProperties properties;
    private final InvitationMessageId messageIds;
    private final BounceService bounceService;

    /** @return how many bounces were acted on */
    public int poll() throws MessagingException {
        final var bounce = properties.getBounce();
        final var protocol = bounce.isImapSsl() ? "imaps" : "imap";
        final var session = Session.getInstance(sessionProperties(protocol));
        try (var store = session.getStore(protocol)) {
            store.connect(bounce.getImapHost(), bounce.getImapPort(), bounce.getImapUsername(),
                    bounce.getImapPassword());
            final var folder = store.getFolder(bounce.getFolder());
            folder.open(Folder.READ_WRITE);
            var handled = 0;
            try {
                final var unread = folder.search(new FlagTerm(new Flags(Flags.Flag.SEEN), false));
                final var batch = Arrays.copyOf(unread, Math.min(unread.length, bounce.getBatchSize()));
                for (final var message : batch) {
                    if (handle(message)) {
                        handled++;
                    }
                }
            } finally {
                // expunges the deleted bounces
                folder.close(true);
            }
            return handled;
        }
    }

    private boolean handle(final Message message) throws MessagingException {
        final BounceReport report;
        try {
            report = BounceReport.read(message, messageIds);
        } catch (final MessagingException | IOException | RuntimeException e) {
            // unreadable: left for operators, read
            log.warn("Bounce mailbox: message {} could not be read ({}); left for operators",
                    message.getMessageNumber(), e.getClass().getSimpleName());
            message.setFlag(Flags.Flag.SEEN, true);
            return false;
        }
        if (report.kind() != BounceReport.Kind.PERMANENT) {
            log.info("Bounce mailbox: message {} left for operators: {}", message.getMessageNumber(), report.kind());
            message.setFlag(Flags.Flag.SEEN, true);
            return false;
        }
        try {
            bounceService.handle(report);
        } catch (final RuntimeException e) {
            log.error("Bounce mailbox: bounce for invitation {} could not be handled; tried again next poll",
                    report.invitationId(), e);
            message.setFlag(Flags.Flag.SEEN, false);
            return false;
        }
        message.setFlag(Flags.Flag.DELETED, true);
        return true;
    }

    private static Properties sessionProperties(final String protocol) {
        final var session = new Properties();
        // Jakarta Mail waits forever by default
        session.put("mail." + protocol + ".connectiontimeout", String.valueOf(TIMEOUT.toMillis()));
        session.put("mail." + protocol + ".timeout", String.valueOf(TIMEOUT.toMillis()));
        session.put("mail." + protocol + ".writetimeout", String.valueOf(TIMEOUT.toMillis()));
        if (protocol.equals("imaps")) {
            session.put("mail.imaps.ssl.checkserveridentity", "true");
        }
        return session;
    }
}
