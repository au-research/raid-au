package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.support.TestProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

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
    @DisplayName("Mail server failure: reported without the address")
    void failureHidesAddress() {
        doThrow(new MailSendException("550 rejected recipient " + TO)).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> sender.send(TO, LINKED))
                .isInstanceOf(EmailDeliveryException.class)
                .hasMessageContaining("10.82841/86bf1b6c")
                .hasMessageNotContaining(TO)
                .hasNoCause();
    }
}
