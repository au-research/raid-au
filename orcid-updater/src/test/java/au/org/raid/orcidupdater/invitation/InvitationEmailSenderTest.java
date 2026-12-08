package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.MailConfig;
import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.support.FakeSmtpServer;
import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.MimeMessagePreparator;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("InvitationEmailSender")
class InvitationEmailSenderTest {
    private static final String TO = "researcher@example.edu";
    private static final String LINK = "https://app.example.org/invitations/abc.def";
    private static final Instant EXPIRES = Instant.parse("2026-11-09T03:00:00Z");
    private static final String MESSAGE_ID = "<invitation.0b0e6b55-1f5b-4b0e-9a57-4a3e2a0b9c11.abc@example.org>";
    private static final String LANDING_PAGE = "https://raid.org/10.82841/86bf1b6c";
    private static final InvitationEmailSender.Content LINKED = new InvitationEmailSender.Content("10.82841/86bf1b6c",
            "Coral reef resilience", "Reef Research Institute", LANDING_PAGE, LINK, EXPIRES);

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final InvitationEmailSender sender = sender(mailSender, TestProperties.complete());

    private static InvitationEmailSender sender(final JavaMailSender mailSender,
                                                final OrcidUpdaterProperties properties) {
        return new InvitationEmailSender(mailSender, new InvitationEmailTemplates(properties), properties);
    }

    /** The message the sender built, prepared as Jakarta Mail would before sending it. */
    private MimeMessage sent() throws Exception {
        final var captor = ArgumentCaptor.forClass(MimeMessagePreparator.class);
        verify(mailSender).send(captor.capture());
        final var message = new MimeMessage(Session.getInstance(new Properties()));
        captor.getValue().prepare(message);
        // as JavaMailSenderImpl does: saving replaces the Message-ID, so it puts a set one back
        final var messageId = message.getMessageID();
        message.saveChanges();
        if (messageId != null) {
            message.setHeader("Message-ID", messageId);
        }
        return message;
    }

    /** The body parts of one content type, decoded. */
    private static List<String> parts(final Part part, final String type) throws Exception {
        final var found = new ArrayList<String>();
        if (part.isMimeType("multipart/*")) {
            final var multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                found.addAll(parts(multipart.getBodyPart(i), type));
            }
        } else if (part.isMimeType(type)) {
            found.add((String) part.getContent());
        }
        return found;
    }

    @Test
    @DisplayName("Sends from the RA's address to the researcher, with the fixed subject")
    void sends() throws Exception {
        sender.send(TO, LINKED, MESSAGE_ID);

        final var message = sent();
        assertThat(message.getFrom()).extracting(Object::toString).containsExactly("orcid-updater@example.org");
        assertThat(message.getRecipients(Message.RecipientType.TO)).extracting(Object::toString).containsExactly(TO);
        assertThat(message.getSubject()).isEqualTo(InvitationEmailSender.SUBJECT);
        assertThat(message.getMessageID()).isEqualTo(MESSAGE_ID);
    }

    @Test
    @DisplayName("One HTML and one plain-text version, with the same details, in UTF-8")
    void bothVersions() throws Exception {
        sender.send(TO, new InvitationEmailSender.Content("10.82841/86bf1b6c", "Récif corallien",
                "Reef Research Institute", LANDING_PAGE, LINK, EXPIRES), MESSAGE_ID);

        final var message = sent();
        final var html = parts(message, "text/html");
        final var text = parts(message, "text/plain");
        assertThat(html).singleElement().asString().contains("Récif corallien", LINK, "9 November 2026")
                .startsWith("<!DOCTYPE html>");
        assertThat(text).singleElement().asString().contains("\"Récif corallien\"", LINK, "9 November 2026",
                "About the project: " + LANDING_PAGE);
    }

    @Test
    @DisplayName("Content never prints the sign-in link")
    void contentToString() {
        assertThat(LINKED.toString()).doesNotContain(LINK).contains("10.82841/86bf1b6c");
    }

    @Test
    @DisplayName("RAiD content never reaches the subject or any other header")
    void fixedSubject() throws Exception {
        sender.send(TO, new InvitationEmailSender.Content("10.1/x", "Title\r\nBcc: someone@example.org",
                "SP\r\nCc: other@example.org", null, LINK, EXPIRES), MESSAGE_ID);

        final var message = sent();
        assertThat(message.getSubject()).isEqualTo(InvitationEmailSender.SUBJECT);
        assertThat(message.getRecipients(Message.RecipientType.BCC)).isNull();
        assertThat(message.getRecipients(Message.RecipientType.CC)).isNull();
    }

    @Test
    @DisplayName("Mail failure with no SMTP reply: a service failure, reported without the address")
    void failureHidesAddress() {
        doThrow(new MailSendException("rejected recipient " + TO)).when(mailSender).send(any(MimeMessagePreparator.class));

        assertThatThrownBy(() -> sender.send(TO, LINKED, MESSAGE_ID))
                .isInstanceOf(EmailDeliveryException.class)
                .hasMessageContaining("10.82841/86bf1b6c")
                .hasMessageNotContaining(TO)
                .hasNoCause();
    }

    @Test
    @DisplayName("Address that can't be parsed: rejected, not retried")
    void unparseableAddress() {
        doThrow(new MailParseException("bad address " + TO)).when(mailSender).send(any(MimeMessagePreparator.class));

        assertThatThrownBy(() -> sender.send(TO, LINKED, MESSAGE_ID))
                .isInstanceOf(EmailAddressRejectedException.class)
                .hasMessageContaining("could not be parsed")
                .hasMessageNotContaining(TO);
    }

    @Nested
    @DisplayName("SMTP replies")
    class Replies {
        @ParameterizedTest
        @CsvSource({
                "'550 5.1.1 <someone@example.edu>: Recipient address rejected', true, '550 5.1.1'",
                "'553 5.1.3 Bad recipient address syntax', true, '553 5.1.3'",
                "'550 No such user here', true, '550'",
                "'550 5.7.1 <someone@example.edu>: Relay access denied', false, '550 5.7.1'",
                "'554 5.7.1 Client host rejected', false, '554 5.7.1'",
                "'450 4.2.1 Mailbox busy', false, '450 4.2.1'"})
        @DisplayName("Permanent rejections of the recipient are its fault; policy (5.7.x) and temporary ones are not")
        void classify(final String reply, final boolean recipient, final String kept) {
            final var parsed = InvitationEmailSender.SmtpReply.parse(reply).orElseThrow();

            assertThat(parsed.isRecipientRejection()).isEqualTo(recipient);
            assertThat(parsed.toString()).isEqualTo(kept);
        }

        @Test
        @DisplayName("Text that is not an SMTP reply is not taken for one")
        void notAReply() {
            assertThat(InvitationEmailSender.SmtpReply.parse("Invalid Addresses")).isEmpty();
            assertThat(InvitationEmailSender.SmtpReply.parse("5501 things")).isEmpty();
            assertThat(InvitationEmailSender.SmtpReply.parse(null)).isEmpty();
        }
    }

    /** Through Jakarta Mail to a fake SMTP server, as the updater sends. */
    @Nested
    @DisplayName("Against an SMTP server")
    class AgainstServer {
        private final FakeSmtpServer server = new FakeSmtpServer();

        @AfterEach
        void stop() {
            server.close();
        }

        private InvitationEmailSender realSender(final int port, final String username) {
            return realSender(port, username, null);
        }

        private InvitationEmailSender realSender(final int port, final String username, final String bounceAddress) {
            final var properties = TestProperties.complete();
            properties.getMail().setBounceAddress(bounceAddress);
            properties.getMail().setHost("127.0.0.1");
            properties.getMail().setPort(port);
            properties.getMail().setStartTls(false);
            properties.getMail().setUsername(username);
            properties.getMail().setPassword(username == null ? null : "wrong");
            final var mailSender = (JavaMailSenderImpl) new MailConfig().javaMailSender(properties);
            // looking up this machine's name for EHLO can take seconds
            mailSender.getJavaMailProperties().put("mail.smtp.localhost", "localhost");
            return sender(mailSender, properties);
        }

        @Test
        @DisplayName("Accepted: sent")
        void accepted() {
            realSender(server.port(), null).send(TO, LINKED, MESSAGE_ID);

            assertThat(server.accepted()).isEqualTo(1);
            // Spring saves the message, which would replace a Message-ID it didn't keep
            assertThat(server.lastMessage()).contains("Message-ID: " + MESSAGE_ID);
            assertThat(server.mailFrom()).isEqualTo("<orcid-updater@example.org>");
        }

        @Test
        @DisplayName("Bounce address set: the envelope sender, so bounces go to the mailbox the updater reads")
        void bounceAddress() {
            realSender(server.port(), null, "bounces@example.org").send(TO, LINKED, MESSAGE_ID);

            assertThat(server.mailFrom()).isEqualTo("<bounces@example.org>");
            assertThat(server.lastMessage()).contains("From: orcid-updater@example.org");
        }

        @Test
        @DisplayName("Address Jakarta Mail can't parse: rejected before connecting, not retried")
        void unparseable() {
            assertThatThrownBy(() -> realSender(server.port(), null).send("someone@@example.edu <", LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailAddressRejectedException.class);
            assertThat(server.accepted()).isZero();
        }

        @Test
        @DisplayName("Recipient rejected permanently (550 5.1.1): address rejected, with only the codes kept")
        void recipientRejected() {
            server.rcptReply("550 5.1.1 <" + TO + ">: Recipient address rejected: User unknown");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailAddressRejectedException.class)
                    .hasMessageContaining("550 5.1.1")
                    .hasMessageNotContaining(TO)
                    .hasMessageNotContaining("User unknown");
        }

        @Test
        @DisplayName("Relaying denied (550 5.7.1): the updater's setup, so a service failure")
        void relayDenied() {
            server.rcptReply("550 5.7.1 <" + TO + ">: Relay access denied");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("550 5.7.1")
                    .hasMessageNotContaining(TO);
        }

        @Test
        @DisplayName("Recipient refused for now (450): a service failure, tried again")
        void temporary() {
            server.rcptReply("450 4.2.1 <" + TO + ">: Mailbox busy");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("450 4.2.1")
                    .hasMessageNotContaining(TO);
        }

        @Test
        @DisplayName("Message refused after the recipient was accepted (554): a service failure")
        void messageRefused() {
            server.dataReply("554 5.6.0 Message rejected");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("554 5.6.0");
        }

        @Test
        @DisplayName("Login refused: a service failure naming the credentials")
        void loginRefused() {
            server.refuseLogin();

            assertThatThrownBy(() -> realSender(server.port(), "orcid-updater").send(TO, LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("credentials");
        }

        @Test
        @DisplayName("Nothing listening: a service failure")
        void unreachable() {
            final var port = server.port();
            server.close();

            assertThatThrownBy(() -> realSender(port, null).send(TO, LINKED, MESSAGE_ID))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("could not be reached");
        }
    }
}
