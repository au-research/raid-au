package au.org.raid.orcidupdater.support;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Messages as they arrive in a bounce mailbox, shaped like those from common mail servers. */
public final class Bounces {
    private Bounces() {
    }

    /**
     * A delivery status notification as Postfix sends it: an explanation, the delivery status
     * and the original message's headers.
     */
    public static String postfix(final String action, final String status, final String originalMessageId) {
        return """
                From: MAILER-DAEMON@mail.example.org (Mail Delivery System)
                To: bounces@example.org
                Subject: Undelivered Mail Returned to Sender
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary="B1"

                --B1
                Content-Type: text/plain; charset=us-ascii

                This is the mail system at host mail.example.org.

                <researcher@example.edu>: host mx.example.edu said: %2$s User unknown

                --B1
                Content-Type: message/delivery-status

                Reporting-MTA: dns; mail.example.org
                Arrival-Date: Thu,  3 Dec 2026 10:00:00 +1100 (AEDT)

                Final-Recipient: rfc822; researcher@example.edu
                Original-Recipient: rfc822;researcher@example.edu
                Action: %1$s
                Status: %2$s
                Remote-MTA: dns; mx.example.edu
                Diagnostic-Code: smtp; 550 %2$s <researcher@example.edu>: Recipient
                    address rejected

                --B1
                Content-Type: text/rfc822-headers

                Message-ID: %3$s
                From: orcid-updater@example.org
                To: researcher@example.edu
                Subject: Confirm your ORCID iD for a research project

                --B1--
                """.formatted(action, status, originalMessageId).replace("\n", "\r\n");
    }

    /** A notification that returns the whole original message, base64-encoded, as some servers do. */
    public static String withOriginalMessage(final String status, final String originalMessageId) {
        final var original = """
                Message-ID: %s
                From: orcid-updater@example.org
                To: researcher@example.edu
                Subject: Confirm your ORCID iD for a research project

                Hello,
                """.formatted(originalMessageId).replace("\n", "\r\n");
        return """
                From: postmaster@example.edu
                To: bounces@example.org
                Subject: Undeliverable: Confirm your ORCID iD for a research project
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary="B2"

                --B2
                Content-Type: text/plain; charset=us-ascii

                Delivery has failed to these recipients or groups.

                --B2
                Content-Type: message/delivery-status

                Reporting-MTA: dns;mx.example.edu

                Final-Recipient: rfc822;researcher@example.edu
                Action: failed
                Status: %s

                --B2
                Content-Type: message/rfc822
                Content-Transfer-Encoding: base64

                %s
                --B2--
                """.formatted(status, java.util.Base64.getMimeEncoder(76, new byte[]{'\n'}).encodeToString(
                        original.getBytes(StandardCharsets.US_ASCII))).replace("\n", "\r\n");
    }

    /** An out-of-office reply, which quotes the invitation's Message-ID but is no delivery report. */
    public static String autoReply(final String originalMessageId) {
        return """
                From: researcher@example.edu
                To: bounces@example.org
                Subject: Automatic reply: Confirm your ORCID iD for a research project
                In-Reply-To: %s
                Auto-Submitted: auto-replied
                Content-Type: text/plain; charset=us-ascii

                I am away until January.
                """.formatted(originalMessageId).replace("\n", "\r\n");
    }

    public static MimeMessage parse(final String raw) {
        try {
            return new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
        } catch (final MessagingException e) {
            throw new IllegalStateException(e);
        }
    }
}
