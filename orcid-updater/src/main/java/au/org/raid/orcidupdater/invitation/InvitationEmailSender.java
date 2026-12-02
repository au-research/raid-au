package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.web.DisplayDates;
import lombok.RequiredArgsConstructor;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * The invitation email (RAID-975): service point name, RAiD title and the link, and nothing that
 * identifies service point staff. Plain text, with a fixed subject so RAiD content can't reach
 * a mail header.
 */
@Component
@RequiredArgsConstructor
public class InvitationEmailSender {
    static final String SUBJECT = "Confirm your ORCID iD for a research project";

    private final JavaMailSender mailSender;
    private final OrcidUpdaterProperties properties;

    /**
     * What goes in one invitation email.
     *
     * @param landingPageUrl the RAiD's landing page, shown with the title; null when the page was
     *                       not live in time, or the RAiD is not open access
     */
    public record Content(String raidHandle, String raidTitle, String servicePointName, String landingPageUrl,
                          String link, Instant expiresAt) {
        /** Never the link: it is a working sign-in link. */
        @Override
        public String toString() {
            return "Content[raidHandle=%s]".formatted(raidHandle);
        }
    }

    /** @throws EmailDeliveryException if the RA's mail server rejects or can't take the message */
    public void send(final String to, final Content content) {
        final var message = new SimpleMailMessage();
        message.setFrom(properties.getMail().getFrom());
        message.setTo(to);
        message.setSubject(SUBJECT);
        message.setText(body(content));

        try {
            mailSender.send(message);
        } catch (final MailException e) {
            // the exception's own message can include the recipient, so it is not passed on
            throw new EmailDeliveryException("Invitation email for %s was not sent: %s"
                    .formatted(content.raidHandle(), e.getClass().getSimpleName()), null);
        }
    }

    String body(final Content content) {
        final var landingPage = content.landingPageUrl() == null
                ? ""
                : "\nAbout the project: %s\n".formatted(content.landingPageUrl());
        return """
                Hello,

                %s has named you as a contributor on the research project "%s". The project has a \
                Research Activity Identifier (RAiD).
                %s
                If you confirm your ORCID iD, %s can add this project to your ORCID record. You \
                decide whether to allow this.

                To confirm, open this link before %s:
                %s

                If you were not expecting this email, you can ignore it. Nothing is added to your \
                ORCID record unless you sign in to ORCID and give permission.
                """.formatted(content.servicePointName(), content.raidTitle(), landingPage,
                properties.getOrcid().getClientName(), DisplayDates.format(content.expiresAt()), content.link());
    }
}
