package au.org.raid.orcidupdater.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.time.Duration;

/**
 * Plain SMTP from the RA's own settings, so mail sending is not tied to any cloud provider.
 * Built from {@link OrcidUpdaterProperties} rather than spring.mail.* so the host and sender are
 * validated with the other required settings.
 */
@Configuration
public class MailConfig {
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(30);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(60);

    @Bean
    public JavaMailSender javaMailSender(final OrcidUpdaterProperties properties) {
        final var mail = properties.getMail();
        final var sender = new JavaMailSenderImpl();
        sender.setHost(mail.getHost());
        sender.setPort(mail.getPort());
        sender.setUsername(mail.getUsername());
        sender.setPassword(mail.getPassword());

        final var javaMailProperties = sender.getJavaMailProperties();
        javaMailProperties.put("mail.smtp.auth", String.valueOf(mail.getUsername() != null));
        javaMailProperties.put("mail.smtp.starttls.enable", String.valueOf(mail.isStartTls()));
        // Jakarta Mail waits forever by default: a mail server that stops answering would hold
        // the worker instead of counting as a service failure
        javaMailProperties.put("mail.smtp.connectiontimeout", String.valueOf(CONNECT_TIMEOUT.toMillis()));
        javaMailProperties.put("mail.smtp.timeout", String.valueOf(READ_TIMEOUT.toMillis()));
        javaMailProperties.put("mail.smtp.writetimeout", String.valueOf(READ_TIMEOUT.toMillis()));
        if (mail.getBounceAddress() != null && !mail.getBounceAddress().isBlank()) {
            // the envelope sender: where mail servers send bounces
            javaMailProperties.put("mail.smtp.from", mail.getBounceAddress().trim());
        }
        return sender;
    }
}
