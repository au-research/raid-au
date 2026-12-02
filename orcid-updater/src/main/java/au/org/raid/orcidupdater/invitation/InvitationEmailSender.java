package au.org.raid.orcidupdater.invitation;

import au.org.raid.orcidupdater.config.OrcidUpdaterProperties;
import au.org.raid.orcidupdater.web.DisplayDates;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import lombok.RequiredArgsConstructor;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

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

    /**
     * Over SMTP only a rejection while sending can be seen. A bounce the mail server sends later,
     * to the sender's address, never reaches the updater.
     *
     * @throws EmailAddressRejectedException the mail server permanently rejected the address
     * @throws EmailDeliveryException        the mail server could not take the message for any
     *                                       other reason; worth trying again
     */
    public void send(final String to, final Content content) {
        try {
            final var message = new SimpleMailMessage();
            message.setFrom(properties.getMail().getFrom());
            message.setTo(to);
            message.setSubject(SUBJECT);
            message.setText(body(content));
            mailSender.send(message);
        } catch (final MailException e) {
            throw classify(e, content.raidHandle());
        }
    }

    /**
     * A permanent (5xx) rejection of the recipient is the address's fault, except a 5.7.x
     * (security or policy) one such as "relaying denied", which is the updater's setup. Anything
     * else, including a temporary (4xx) rejection, is a service failure.
     * The exceptions' own messages can include the recipient, so only the reply code and the
     * enhanced status code are kept.
     */
    static RuntimeException classify(final MailException e, final String raidHandle) {
        final var prefix = "Invitation email for %s was not sent: ".formatted(raidHandle);
        if (e instanceof MailParseException) {
            return new EmailAddressRejectedException(prefix + "the address could not be parsed");
        }
        if (e instanceof MailAuthenticationException) {
            return new EmailDeliveryException(prefix + "the mail server refused the updater's credentials", null);
        }
        final var causes = new ArrayList<Throwable>();
        if (e instanceof MailSendException send) {
            causes.addAll(send.getFailedMessages().values());
        }
        causes.add(e.getCause());

        final var chain = causes.stream().filter(Objects::nonNull).flatMap(InvitationEmailSender::chain).toList();
        final var reply = chain.stream().map(Throwable::getMessage).map(SmtpReply::parse)
                .flatMap(Optional::stream).findFirst();
        final var addressRejected = chain.stream().anyMatch(cause -> cause instanceof SendFailedException failed
                && failed.getInvalidAddresses() != null && failed.getInvalidAddresses().length > 0);

        if (addressRejected && reply.map(SmtpReply::isRecipientRejection).orElse(true)) {
            return new EmailAddressRejectedException(prefix + "the mail server rejected the address"
                    + reply.map(r -> " (" + r + ")").orElse(""));
        }
        return new EmailDeliveryException(prefix + reply.map(r -> "the mail server replied " + r)
                .orElseGet(() -> "the mail server could not be reached or failed ("
                        + chain.stream().reduce((first, second) -> second).orElse(e).getClass().getSimpleName()
                        + ")"), null);
    }

    /** Each cause, following both getCause and Jakarta Mail's getNextException, without repeats. */
    private static Stream<Throwable> chain(final Throwable start) {
        final var seen = new LinkedHashSet<Throwable>();
        final var pending = new ArrayDeque<Throwable>();
        pending.add(start);
        while (!pending.isEmpty() && seen.size() < 20) {
            final var current = pending.poll();
            if (current == null || !seen.add(current)) {
                continue;
            }
            if (current.getCause() != null) {
                pending.add(current.getCause());
            }
            if (current instanceof MessagingException messaging && messaging.getNextException() != null) {
                pending.add(messaging.getNextException());
            }
        }
        return seen.stream();
    }

    /** An SMTP reply's code and enhanced status code (RFC 3463), never its text. */
    record SmtpReply(int code, String enhancedStatus) {
        private static final Pattern REPLY = Pattern.compile("^(\\d{3})(?:[ -](\\d\\.\\d{1,3}\\.\\d{1,3}))?\\b.*",
                Pattern.DOTALL);

        static Optional<SmtpReply> parse(final String message) {
            if (message == null) {
                return Optional.empty();
            }
            final var matcher = REPLY.matcher(message.strip());
            return matcher.matches()
                    ? Optional.of(new SmtpReply(Integer.parseInt(matcher.group(1)), matcher.group(2)))
                    : Optional.empty();
        }

        boolean isRecipientRejection() {
            return code >= 500 && code <= 599 && (enhancedStatus == null || !enhancedStatus.startsWith("5.7."));
        }

        @Override
        public String toString() {
            return enhancedStatus == null ? String.valueOf(code) : code + " " + enhancedStatus;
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
