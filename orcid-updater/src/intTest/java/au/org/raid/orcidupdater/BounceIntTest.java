package au.org.raid.orcidupdater;

import au.org.raid.orcidupdater.bounce.BounceMailbox;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient;
import au.org.raid.orcidupdater.raidapi.RaidSummary;
import au.org.raid.orcidupdater.status.ContributorStatus;
import au.org.raid.orcidupdater.status.ContributorStatusService;
import au.org.raid.orcidupdater.work.WorkProcessor;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Bounces end to end, against a real PostgreSQL and a real mail server (GreenMail) for both SMTP
 * and IMAP: the invitation email is sent through it, its Message-ID read from the recipient's
 * mailbox, a bounce quoting it delivered to the bounce mailbox, and the mailbox polled.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("Bounces")
class BounceIntTest {
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String ORCID_ID = "https://orcid.org/0000-0002-1825-0097";
    private static final String EMAIL = "researcher@example.edu";
    private static final String BOUNCES = "bounces@example.org";
    private static final int SMTP = 3025;
    private static final int IMAP = 3143;
    private static final Pattern LINK = Pattern.compile("https://app\\.example\\.org/invitations/([A-Za-z0-9_.-]+)");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.8")
            .withDatabaseName("orcid_updater").withUsername("orcid_updater").withPassword("supersecret");

    /** Any login works, and a mailbox is created for each address mail is sent to. */
    @Container
    static final GenericContainer<?> MAIL = new GenericContainer<>("greenmail/standalone:2.1.15")
            .withEnv("GREENMAIL_OPTS",
                    "-Dgreenmail.setup.test.smtp -Dgreenmail.setup.test.imap -Dgreenmail.hostname=0.0.0.0 "
                            + "-Dgreenmail.auth.disabled")
            .withExposedPorts(SMTP, IMAP);

    @DynamicPropertySource
    static void properties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("orcid-updater.orcid.client-id", () -> "APP-TEST");
        registry.add("orcid-updater.orcid.client-secret", () -> "test");
        registry.add("orcid-updater.orcid.client-name", () -> "ARDC RAiD Service");
        registry.add("orcid-updater.orcid.base-url", () -> "https://sandbox.orcid.org");
        registry.add("orcid-updater.orcid.api-url", () -> "https://api.sandbox.orcid.org/v3.0");
        registry.add("orcid-updater.raid-api.base-url", () -> "http://localhost:1");
        registry.add("orcid-updater.keycloak.issuer-uri", () -> "http://localhost:1/realms/raid");
        registry.add("orcid-updater.mail.host", MAIL::getHost);
        registry.add("orcid-updater.mail.port", () -> MAIL.getMappedPort(SMTP));
        registry.add("orcid-updater.mail.start-tls", () -> "false");
        registry.add("orcid-updater.mail.from", () -> "orcid-updater@example.org");
        registry.add("orcid-updater.mail.bounce-address", () -> BOUNCES);
        registry.add("orcid-updater.bounce.imap-host", MAIL::getHost);
        registry.add("orcid-updater.bounce.imap-port", () -> MAIL.getMappedPort(IMAP));
        registry.add("orcid-updater.bounce.imap-ssl", () -> "false");
        registry.add("orcid-updater.bounce.imap-username", () -> BOUNCES);
        registry.add("orcid-updater.bounce.imap-password", () -> "any");
        registry.add("orcid-updater.email-hash-secret", () -> "int-test-email-hash-secret");
        registry.add("orcid-updater.token-encryption-key", () -> "int-test-token-encryption-key-32-chars");
        registry.add("orcid-updater.link-encryption-key", () -> "int-test-link-encryption-key-32-chars");
        registry.add("orcid-updater.api-key", () -> "int-test-api-key");
        registry.add("orcid-updater.app-base-url", () -> "https://app.example.org");
        registry.add("orcid-updater.contact-email", () -> "privacy@example.org");
        registry.add("orcid-updater.registration-agency-name", () -> "Example RA");
        // these tests drive the work queue and the bounce mailbox themselves
        registry.add("orcid-updater.work.enabled", () -> "false");
    }

    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private WorkProcessor workProcessor;
    @Autowired
    private ContributorStatusService statusService;
    @Autowired
    private BounceMailbox bounceMailbox;

    @MockitoBean
    private RaidApiClient raidApiClient;
    @MockitoBean
    private RaidServiceClient raidServiceClient;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() throws Exception {
        jdbcTemplate.update("DELETE FROM orcid_updater.invitation");
        jdbcTemplate.update("DELETE FROM orcid_updater.work_item");
        jdbcTemplate.update("UPDATE orcid_updater.invitation_send_health SET consecutive_failures = 0, "
                + "last_failure = NULL, last_failure_at = NULL, last_success_at = NULL");
        emptyMailbox(EMAIL);
        emptyMailbox(BOUNCES);
        when(jwtDecoder.decode(anyString())).thenAnswer(call -> Jwt.withTokenValue(call.getArgument(0))
                .header("alg", "none").subject("minter").issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300)).build());
        // embargoed, so the email is sent without waiting for a landing page
        when(raidApiClient.findEditableRaid(HANDLE, "minter-token")).thenReturn(new RaidSummary(HANDLE,
                "Coral reef resilience", "Reef Research Institute", List.of(ORCID_ID), "https://raid.org/" + HANDLE,
                false));
    }

    /** Invites the researcher and sends the email through the mail server; returns it as received. */
    private Message inviteAndSend() throws Exception {
        final var headers = new HttpHeaders();
        headers.setBearerAuth("minter-token");
        headers.setContentType(MediaType.APPLICATION_JSON);
        final var body = """
                {"handle": "%s", "contributorId": "%s", "email": "%s"}
                """.formatted(HANDLE, ORCID_ID, EMAIL);
        assertThat(restTemplate.exchange("/invitations", HttpMethod.POST, new HttpEntity<>(body, headers), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        jdbcTemplate.update("UPDATE orcid_updater.work_item SET next_attempt_at = now() - interval '1 second'");
        workProcessor.processDue();

        final var received = messages(EMAIL);
        assertThat(received).hasSize(1);
        return received.get(0);
    }

    private static String linkToken(final Message received) throws Exception {
        final var out = new java.io.ByteArrayOutputStream();
        received.writeTo(out);
        final var matcher = LINK.matcher(out.toString(StandardCharsets.UTF_8));
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    /** What every mailbox holds: subject and whether it has been read. */
    private record Held(String subject, boolean seen) {
    }

    /** Copies of the messages in a mailbox, readable after it is closed. */
    private static List<Message> messages(final String user) throws Exception {
        final var copies = new ArrayList<Message>();
        try (var store = Session.getInstance(new Properties()).getStore("imap")) {
            store.connect(MAIL.getHost(), MAIL.getMappedPort(IMAP), user, "any");
            final var folder = store.getFolder("INBOX");
            folder.open(Folder.READ_ONLY);
            for (final var message : folder.getMessages()) {
                copies.add(new MimeMessage((MimeMessage) message));
            }
            folder.close(false);
        }
        return copies;
    }

    private static List<Held> held(final String user) throws Exception {
        final var held = new ArrayList<Held>();
        try (var store = Session.getInstance(new Properties()).getStore("imap")) {
            store.connect(MAIL.getHost(), MAIL.getMappedPort(IMAP), user, "any");
            final var folder = store.getFolder("INBOX");
            folder.open(Folder.READ_ONLY);
            for (final var message : folder.getMessages()) {
                held.add(new Held(message.getSubject(), message.isSet(Flags.Flag.SEEN)));
            }
            folder.close(false);
        }
        return held;
    }

    private static void emptyMailbox(final String user) throws Exception {
        try (var store = Session.getInstance(new Properties()).getStore("imap")) {
            store.connect(MAIL.getHost(), MAIL.getMappedPort(IMAP), user, "any");
            final var folder = store.getFolder("INBOX");
            folder.open(Folder.READ_WRITE);
            for (final var message : folder.getMessages()) {
                message.setFlag(Flags.Flag.DELETED, true);
            }
            folder.close(true);
        }
    }

    /** Delivers a message as written, over plain SMTP, as a mail server returns a bounce. */
    private static void deliver(final String raw) {
        try (var socket = new Socket(MAIL.getHost(), MAIL.getMappedPort(SMTP))) {
            final var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            final Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.US_ASCII);
            expect(in, "220");
            command(out, in, "HELO mx.example.edu", "250");
            // GreenMail ignores the null sender (<>) real bounces use
            command(out, in, "MAIL FROM:<MAILER-DAEMON@mx.example.edu>", "250");
            command(out, in, "RCPT TO:<" + BOUNCES + ">", "250");
            command(out, in, "DATA", "354");
            out.write(raw.replace("\r\n", "\n").replace("\n", "\r\n"));
            command(out, in, "\r\n.", "250");
            command(out, in, "QUIT", "221");
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void command(final Writer out, final BufferedReader in, final String line, final String expected)
            throws IOException {
        out.write(line + "\r\n");
        out.flush();
        expect(in, expected);
    }

    private static void expect(final BufferedReader in, final String code) throws IOException {
        String line;
        do {
            line = in.readLine();
        } while (line != null && line.length() > 3 && line.charAt(3) == '-');
        assertThat(line).startsWith(code);
    }

    private static String bounce(final String action, final String status, final String originalMessageId) {
        return """
                From: MAILER-DAEMON@mx.example.edu (Mail Delivery System)
                To: %4$s
                Subject: Undelivered Mail Returned to Sender
                MIME-Version: 1.0
                Content-Type: multipart/report; report-type=delivery-status; boundary="B1"

                --B1
                Content-Type: text/plain; charset=us-ascii

                <researcher@example.edu>: %2$s User unknown

                --B1
                Content-Type: message/delivery-status

                Reporting-MTA: dns; mx.example.edu

                Final-Recipient: rfc822; researcher@example.edu
                Action: %1$s
                Status: %2$s

                --B1
                Content-Type: text/rfc822-headers

                Message-ID: %3$s
                Subject: Confirm your ORCID iD for a research project

                --B1--
                """.formatted(action, status, originalMessageId, BOUNCES);
    }

    private static String autoReply(final String originalMessageId) {
        return """
                From: researcher@example.edu
                To: %s
                Subject: Automatic reply
                In-Reply-To: %s
                Auto-Submitted: auto-replied

                I am away until January.
                """.formatted(BOUNCES, originalMessageId);
    }

    private Map<String, Object> invitationRow() {
        return jdbcTemplate.queryForMap("SELECT * FROM orcid_updater.invitation WHERE orcid_id = ?", ORCID_ID);
    }

    private int consecutiveFailures() {
        return jdbcTemplate.queryForObject(
                "SELECT consecutive_failures FROM orcid_updater.invitation_send_health", Integer.class);
    }

    @Test
    @DisplayName("Sent with an invitation Message-ID, from the bounce address as envelope sender")
    void messageId() throws Exception {
        final var received = inviteAndSend();

        assertThat(received.getHeader("Message-ID")[0])
                .matches("<invitation\\.[0-9a-f-]{36}\\.[A-Za-z0-9_-]{22}@example\\.org>");
        assertThat(received.getHeader("Return-Path")[0]).isEqualTo("<" + BOUNCES + ">");
        assertThat(received.getFrom()[0].toString()).isEqualTo("orcid-updater@example.org");
    }

    @Test
    @DisplayName("Permanent bounce: invitation failed, link expired, AUTHENTICATION_FAILED, bounce deleted, "
            + "everything else left read; no service failure")
    void permanentBounce() throws Exception {
        final var received = inviteAndSend();
        final var messageId = received.getHeader("Message-ID")[0];
        final var token = linkToken(received);
        assertThat(restTemplate.getForEntity("/invitations/" + token, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        jdbcTemplate.update("DELETE FROM orcid_updater.work_item");

        deliver(autoReply(messageId));
        deliver(bounce("delayed", "4.4.7", messageId));
        deliver(bounce("failed", "5.1.1", messageId));

        assertThat(bounceMailbox.poll()).isEqualTo(1);

        assertThat(invitationRow().get("send_failed_at")).isNotNull();
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AUTHENTICATION_FAILED);
        assertThat(jdbcTemplate.queryForList("SELECT kind FROM orcid_updater.work_item", String.class))
                .containsExactly("STATUS");
        final var opened = restTemplate.getForEntity("/invitations/" + token, Map.class);
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(opened.getBody()).containsEntry("code", "INVITATION_EXPIRED");
        assertThat(held(BOUNCES)).containsExactlyInAnyOrder(new Held("Automatic reply", true),
                new Held("Undelivered Mail Returned to Sender", true));
        assertThat(consecutiveFailures()).isZero();

        // polling again finds nothing new
        assertThat(bounceMailbox.poll()).isZero();
        assertThat(held(BOUNCES)).hasSize(2);
    }

    @Test
    @DisplayName("Bounce on policy grounds (5.7.x): invitation failed too, and counted as a service failure")
    void policyBounce() throws Exception {
        final var messageId = inviteAndSend().getHeader("Message-ID")[0];

        deliver(bounce("failed", "5.7.26", messageId));

        assertThat(bounceMailbox.poll()).isEqualTo(1);
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AUTHENTICATION_FAILED);
        assertThat(consecutiveFailures()).isEqualTo(1);
        assertThat(held(BOUNCES)).isEmpty();
    }

    @Test
    @DisplayName("A forged bounce: the invitation is untouched and the message left for operators")
    void forged() throws Exception {
        final var messageId = inviteAndSend().getHeader("Message-ID")[0];
        final var forged = messageId.replaceAll("\\.[A-Za-z0-9_-]{22}@", ".AAAAAAAAAAAAAAAAAAAAAA@");

        deliver(bounce("failed", "5.1.1", forged));

        assertThat(bounceMailbox.poll()).isZero();
        assertThat(invitationRow().get("send_failed_at")).isNull();
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AWAITING_AUTHENTICATION);
        assertThat(held(BOUNCES)).containsExactly(new Held("Undelivered Mail Returned to Sender", true));
    }

    @Test
    @DisplayName("A bounce after the researcher signed in: nothing changes, and the bounce is deleted")
    void afterSignIn() throws Exception {
        final var messageId = inviteAndSend().getHeader("Message-ID")[0];
        jdbcTemplate.update("UPDATE orcid_updater.invitation SET used_at = now(), authenticated_orcid_id = orcid_id");

        deliver(bounce("failed", "5.1.1", messageId));

        assertThat(bounceMailbox.poll()).isEqualTo(1);
        assertThat(invitationRow().get("send_failed_at")).isNull();
        assertThat(held(BOUNCES)).isEmpty();
    }
}
