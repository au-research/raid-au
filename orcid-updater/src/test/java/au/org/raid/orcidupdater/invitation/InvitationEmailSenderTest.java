package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.MailConfig;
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
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.time.Instant;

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
    private static final String LANDING_PAGE = "https://raid.org/10.82841/86bf1b6c";
    private static final InvitationEmailSender.Content LINKED = new InvitationEmailSender.Content("10.82841/86bf1b6c",
            "Coral reef resilience", "Reef Research Institute", LANDING_PAGE, LINK, EXPIRES);
    private static final InvitationEmailSender.Content PLAIN = new InvitationEmailSender.Content("10.82841/86bf1b6c",
            "Coral reef resilience", "Reef Research Institute", null, LINK, EXPIRES);

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final InvitationEmailSender sender = new InvitationEmailSender(mailSender, TestProperties.complete());

    @Test
    @DisplayName("Sends from the RA's address with the service point name, RAiD title, client name, link and expiry")
    void sends() {
        sender.send(TO, LINKED);

        final var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        final var message = captor.getValue();
        assertThat(message.getFrom()).isEqualTo("orcid-updater@example.org");
        assertThat(message.getTo()).containsExactly(TO);
        assertThat(message.getSubject()).isEqualTo(InvitationEmailSender.SUBJECT);
        assertThat(message.getText()).contains("Reef Research Institute", "\"Coral reef resilience\"",
                "ARDC RAiD Service", LINK, "9 November 2026");
    }

    @Test
    @DisplayName("Landing page live: the email gives the RAiD's landing page with the title")
    void linkedTitle() {
        assertThat(sender.body(LINKED)).contains("\"Coral reef resilience\"", "About the project: " + LANDING_PAGE);
    }

    @Test
    @DisplayName("Landing page not live: the title is plain text and the sign-in link is still there")
    void plainTitle() {
        assertThat(sender.body(PLAIN)).contains("\"Coral reef resilience\"", LINK)
                .doesNotContain("About the project").doesNotContain("raid.org");
    }

    @Test
    @DisplayName("Content never prints the sign-in link")
    void contentToString() {
        assertThat(LINKED.toString()).doesNotContain(LINK).contains("10.82841/86bf1b6c");
    }

    @Test
    @DisplayName("RAiD content never reaches the subject line")
    void fixedSubject() {
        sender.send(TO, new InvitationEmailSender.Content("10.1/x", "Title\r\nBcc: someone@example.org", "SP", null,
                LINK, EXPIRES));

        final var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        assertThat(captor.getValue().getSubject()).isEqualTo(InvitationEmailSender.SUBJECT);
        assertThat(captor.getValue().getBcc()).isNull();
    }

    @Test
    @DisplayName("Mail failure with no SMTP reply: a service failure, reported without the address")
    void failureHidesAddress() {
        doThrow(new MailSendException("rejected recipient " + TO)).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> sender.send(TO, LINKED))
                .isInstanceOf(EmailDeliveryException.class)
                .hasMessageContaining("10.82841/86bf1b6c")
                .hasMessageNotContaining(TO)
                .hasNoCause();
    }

    @Test
    @DisplayName("Address that can't be parsed: rejected, not retried")
    void unparseableAddress() {
        doThrow(new MailParseException("bad address " + TO)).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> sender.send(TO, LINKED))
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
            final var properties = TestProperties.complete();
            properties.getMail().setHost("127.0.0.1");
            properties.getMail().setPort(port);
            properties.getMail().setStartTls(false);
            properties.getMail().setUsername(username);
            properties.getMail().setPassword(username == null ? null : "wrong");
            final var mailSender = (JavaMailSenderImpl) new MailConfig().javaMailSender(properties);
            // looking up this machine's name for EHLO can take seconds
            mailSender.getJavaMailProperties().put("mail.smtp.localhost", "localhost");
            return new InvitationEmailSender(mailSender, properties);
        }

        @Test
        @DisplayName("Accepted: sent")
        void accepted() {
            realSender(server.port(), null).send(TO, LINKED);

            assertThat(server.accepted()).isEqualTo(1);
        }

        @Test
        @DisplayName("Recipient rejected permanently (550 5.1.1): address rejected, with only the codes kept")
        void recipientRejected() {
            server.rcptReply("550 5.1.1 <" + TO + ">: Recipient address rejected: User unknown");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED))
                    .isInstanceOf(EmailAddressRejectedException.class)
                    .hasMessageContaining("550 5.1.1")
                    .hasMessageNotContaining(TO)
                    .hasMessageNotContaining("User unknown");
        }

        @Test
        @DisplayName("Relaying denied (550 5.7.1): the updater's setup, so a service failure")
        void relayDenied() {
            server.rcptReply("550 5.7.1 <" + TO + ">: Relay access denied");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("550 5.7.1")
                    .hasMessageNotContaining(TO);
        }

        @Test
        @DisplayName("Recipient refused for now (450): a service failure, tried again")
        void temporary() {
            server.rcptReply("450 4.2.1 <" + TO + ">: Mailbox busy");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("450 4.2.1")
                    .hasMessageNotContaining(TO);
        }

        @Test
        @DisplayName("Message refused after the recipient was accepted (554): a service failure")
        void messageRefused() {
            server.dataReply("554 5.6.0 Message rejected");

            assertThatThrownBy(() -> realSender(server.port(), null).send(TO, LINKED))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("554 5.6.0");
        }

        @Test
        @DisplayName("Login refused: a service failure naming the credentials")
        void loginRefused() {
            server.refuseLogin();

            assertThatThrownBy(() -> realSender(server.port(), "orcid-updater").send(TO, LINKED))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("credentials");
        }

        @Test
        @DisplayName("Nothing listening: a service failure")
        void unreachable() {
            final var port = server.port();
            server.close();

            assertThatThrownBy(() -> realSender(port, null).send(TO, LINKED))
                    .isInstanceOf(EmailDeliveryException.class)
                    .hasMessageContaining("could not be reached");
        }
    }
}
