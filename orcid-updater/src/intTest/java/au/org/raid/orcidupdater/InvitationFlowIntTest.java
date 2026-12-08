package au.org.raid.orcidupdater;

import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.crypto.InvitationLinkToken;
import au.org.raid.orcidupdater.crypto.LinkCipher;
import au.org.raid.orcidupdater.raidapi.RaidApiClient;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient;
import au.org.raid.orcidupdater.raidapi.RaidSummary;
import au.org.raid.orcidupdater.status.ContributorStatus;
import au.org.raid.orcidupdater.status.ContributorStatusService;
import au.org.raid.orcidupdater.work.WorkProcessor;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.Address;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.MimeMessagePreparator;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Invitations against a real PostgreSQL and a stubbed landing page host.
 * The RAiD API, Keycloak and the mail server are stubbed; the database, transactions, advisory
 * lock, crypto, work queue and landing page requests are real. The worker is driven by the test.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DisplayName("Invitation flow")
class InvitationFlowIntTest {
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String ORCID_ID = "https://orcid.org/0000-0002-1825-0097";
    private static final String EMAIL = "researcher@example.edu";

    /** The landing page host: answers 200 with an empty page until the page is "built". */
    private static final HttpServer PAGES = startPages();
    private static final AtomicBoolean PAGE_BUILT = new AtomicBoolean();
    private static final AtomicInteger PAGE_REQUESTS = new AtomicInteger();
    private static final String PAGES_BASE = "http://127.0.0.1:" + PAGES.getAddress().getPort() + "/";
    private static final String RAID_URL = PAGES_BASE + HANDLE;

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.8")
            .withDatabaseName("orcid_updater").withUsername("orcid_updater").withPassword("supersecret");

    private static HttpServer startPages() {
        try {
            final var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                PAGE_REQUESTS.incrementAndGet();
                final var page = PAGE_BUILT.get()
                        ? "<html><head><title>Coral reef resilience — RAiD " + HANDLE + "</title></head></html>"
                        : "<html><head><title>main</title></head></html>";
                final var bytes = page.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
            return server;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterAll
    static void stopPages() {
        PAGES.stop(0);
    }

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
        registry.add("orcid-updater.mail.host", () -> "localhost");
        registry.add("orcid-updater.mail.from", () -> "orcid-updater@example.org");
        registry.add("orcid-updater.email-hash-secret", () -> "int-test-email-hash-secret");
        registry.add("orcid-updater.token-encryption-key", () -> "int-test-token-encryption-key-32-chars");
        registry.add("orcid-updater.link-encryption-key", () -> "int-test-link-encryption-key-32-chars");
        registry.add("orcid-updater.api-key", () -> "int-test-api-key");
        registry.add("orcid-updater.app-base-url", () -> "https://app.example.org");
        registry.add("orcid-updater.contact-email", () -> "privacy@example.org");
        registry.add("orcid-updater.registration-agency-name", () -> "Example RA");
        registry.add("orcid-updater.invitation.landing-page.base-url", () -> PAGES_BASE);
        // these tests drive the work queue themselves
        registry.add("orcid-updater.work.enabled", () -> "false");
    }

    @Autowired
    private TestRestTemplate restTemplate;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EmailHasher emailHasher;
    @Autowired
    private LinkCipher linkCipher;
    @Autowired
    private WorkProcessor workProcessor;
    @Autowired
    private ContributorStatusService statusService;

    @MockitoBean
    private RaidApiClient raidApiClient;
    @MockitoBean
    private RaidServiceClient raidServiceClient;
    @MockitoBean
    private JavaMailSender mailSender;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM orcid_updater.invitation");
        jdbcTemplate.update("DELETE FROM orcid_updater.work_item");
        jdbcTemplate.update("DELETE FROM orcid_updater.researcher");
        jdbcTemplate.update("UPDATE orcid_updater.invitation_send_health SET consecutive_failures = 0, "
                + "last_failure = NULL, last_failure_at = NULL, last_success_at = NULL");
        reset(mailSender);
        PAGE_BUILT.set(false);
        PAGE_REQUESTS.set(0);
        when(jwtDecoder.decode(anyString())).thenAnswer(call -> Jwt.withTokenValue(call.getArgument(0))
                .header("alg", "none").subject("minter").issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300)).build());
        raidIs(true);
    }

    private void raidIs(final boolean open) {
        when(raidApiClient.findEditableRaid(HANDLE, "minter-token")).thenReturn(new RaidSummary(HANDLE,
                "Coral reef resilience", "Reef Research Institute", List.of(ORCID_ID), RAID_URL, open));
    }

    private ResponseEntity<Map> invite(final String email) {
        final var headers = new HttpHeaders();
        headers.setBearerAuth("minter-token");
        headers.setContentType(MediaType.APPLICATION_JSON);
        final var body = """
                {"handle": "%s", "contributorId": "%s", "email": "%s"}
                """.formatted(HANDLE, ORCID_ID, email);
        return restTemplate.exchange("/invitations", HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    /** Runs the worker once, with every queued item due now. */
    private void runWorker() {
        jdbcTemplate.update("UPDATE orcid_updater.work_item SET next_attempt_at = now() - interval '1 second'");
        workProcessor.processDue();
    }

    private int invitationCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM orcid_updater.invitation", Integer.class);
    }

    private Map<String, Object> invitationRow() {
        return jdbcTemplate.queryForMap("SELECT * FROM orcid_updater.invitation WHERE orcid_id = ?", ORCID_ID);
    }

    private List<String> workItems() {
        return jdbcTemplate.queryForList("SELECT kind FROM orcid_updater.work_item ORDER BY kind", String.class);
    }

    /** The one email sent, prepared as Jakarta Mail would before sending it. */
    private MimeMessage sent() {
        final var captor = ArgumentCaptor.forClass(MimeMessagePreparator.class);
        verify(mailSender).send(captor.capture());
        try {
            final var message = new MimeMessage(Session.getInstance(new Properties()));
            captor.getValue().prepare(message);
            message.saveChanges();
            assertThat(message.getRecipients(Message.RecipientType.TO)).extracting(Object::toString)
                    .containsExactly(EMAIL);
            return message;
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The decoded body part of one content type. */
    private static String part(final Part part, final String type) {
        try {
            if (part.isMimeType(type)) {
                return (String) part.getContent();
            }
            if (part.isMimeType("multipart/*")) {
                final var multipart = (Multipart) part.getContent();
                for (int i = 0; i < multipart.getCount(); i++) {
                    final var found = part(multipart.getBodyPart(i), type);
                    if (found != null) {
                        return found;
                    }
                }
            }
            return null;
        } catch (final Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String sentText() {
        return part(sent(), "text/plain");
    }

    private static String link(final String text) {
        final var start = text.indexOf("https://app.example.org/invitations/");
        return text.substring(start, text.indexOf('\n', start));
    }

    @Test
    @DisplayName("New invitation: stored waiting with no link token, send queued, no email yet, no expiry returned")
    void newInvitation() {
        final var response = invite("researcher@example.edu");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("status", "AWAITING_AUTHENTICATION")
                .containsEntry("emailQueued", true).containsEntry("expiresAt", null);
        final var row = invitationRow();
        assertThat(row.get("token_hash")).isNull();
        assertThat(row.get("sent_at")).isNull();
        assertThat(row.get("email_encrypted")).isNotNull();
        assertThat(workItems()).containsExactly("INVITATION_SEND", "STATUS");
        verify(mailSender, never()).send(any(MimeMessagePreparator.class));
    }

    @Test
    @DisplayName("Landing page not built yet (200 with an empty page): no email, checked again after the interval")
    void waitsForLandingPage() {
        invite(EMAIL);

        runWorker();

        assertThat(PAGE_REQUESTS).hasValue(1);
        verify(mailSender, never()).send(any(MimeMessagePreparator.class));
        final var next = jdbcTemplate.queryForMap(
                "SELECT next_attempt_at, attempts, failure FROM orcid_updater.work_item WHERE kind = 'INVITATION_SEND'");
        assertThat(((java.sql.Timestamp) next.get("next_attempt_at")).toInstant())
                .isCloseTo(Instant.now().plus(Duration.ofMinutes(15)), within(Duration.ofMinutes(1)));
        // waiting is not a failure
        assertThat(next).containsEntry("attempts", 0).containsEntry("failure", null);
    }

    @Test
    @DisplayName("Landing page live: email sent with the title linked; token issued, address deleted, expiry from the send")
    void sendsOnceLive() {
        invite(EMAIL);
        runWorker();
        PAGE_BUILT.set(true);

        runWorker();

        final var message = sent();
        final var text = part(message, "text/plain");
        assertThat(text).contains("\"Coral reef resilience\"", "About the project: " + RAID_URL);
        assertThat(part(message, "text/html")).contains("<a href=\"" + RAID_URL + "\"", ">Coral reef resilience</a>",
                "Sent by Example RA on behalf of");
        final var link = link(text);
        final var token = InvitationLinkToken.parse(link.substring(link.lastIndexOf('/') + 1)).orElseThrow();
        final var row = invitationRow();
        assertThat(row.get("token_hash")).isEqualTo(token.lookupHash());
        assertThat(linkCipher.decrypt(token.sealedEmailHash(), token.random())).contains(emailHasher.hash(EMAIL));
        assertThat(row.get("email_encrypted")).isNull();
        assertThat(row.get("title_linked")).isEqualTo(true);
        final var sentAt = ((java.sql.Timestamp) row.get("sent_at")).toInstant();
        assertThat(((java.sql.Timestamp) row.get("expires_at")).toInstant()).isEqualTo(sentAt.plus(Duration.ofDays(14)));
        assertThat(workItems()).doesNotContain("INVITATION_SEND");

        // the link now works
        final var opened = restTemplate.getForEntity("/invitations/" + link.substring(link.lastIndexOf('/') + 1), Map.class);
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("Landing page still not live at the wait limit: sent with the title as plain text and the sign-in link")
    void sendsAtLimit() {
        invite(EMAIL);
        jdbcTemplate.update("UPDATE orcid_updater.invitation SET created_at = now() - interval '3 hours 1 minute'");

        runWorker();

        final var text = sentText();
        assertThat(text).contains("\"Coral reef resilience\"", "https://app.example.org/invitations/")
                .doesNotContain(RAID_URL);
        assertThat(invitationRow().get("title_linked")).isEqualTo(false);
    }

    @Test
    @DisplayName("Embargoed RAiD: sent straight away with the title as plain text; the landing page is not requested")
    void embargoed() {
        raidIs(false);
        invite(EMAIL);

        runWorker();

        assertThat(sentText()).doesNotContain(RAID_URL);
        assertThat(PAGE_REQUESTS).hasValue(0);
    }

    @Test
    @DisplayName("The address is stored only encrypted while waiting, and not at all once sent")
    void addressOnlyEncrypted() {
        invite(EMAIL);
        final var fingerprintHex = jdbcTemplate.queryForObject("SELECT encode(?::bytea, 'hex')", String.class,
                (Object) emailHasher.hash(EMAIL));
        final var addressHex = jdbcTemplate.queryForObject("SELECT encode(convert_to(?, 'UTF8'), 'hex')", String.class,
                EMAIL);

        final var waiting = jdbcTemplate.queryForObject(
                "SELECT row_to_json(i)::text FROM orcid_updater.invitation i", String.class);
        assertThat(waiting).doesNotContainIgnoringCase("researcher").doesNotContain("example.edu")
                .doesNotContain(fingerprintHex).doesNotContain(addressHex);

        PAGE_BUILT.set(true);
        runWorker();

        assertThat(invitationRow().get("email_encrypted")).isNull();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orcid_updater.researcher", Integer.class)).isZero();
    }

    @Test
    @DisplayName("Unsent invitation expires: the encrypted address is deleted")
    void expiryDeletesAddress() {
        invite(EMAIL);
        jdbcTemplate.update("UPDATE orcid_updater.invitation SET expires_at = now() - interval '1 minute'");

        workProcessor.processDue();

        assertThat(invitationRow().get("email_encrypted")).isNull();
        verify(mailSender, never()).send(any(MimeMessagePreparator.class));
    }

    @Test
    @DisplayName("Second save while the first is waiting or sent: no second email or row")
    void onePerPerson() {
        invite(EMAIL);

        final var whileWaiting = invite(EMAIL);
        assertThat(whileWaiting.getBody()).containsEntry("emailQueued", false).containsEntry("expiresAt", null);

        PAGE_BUILT.set(true);
        runWorker();
        clearInvocations(mailSender);

        final var afterSend = invite(EMAIL);
        assertThat(afterSend.getBody()).containsEntry("emailQueued", false);
        assertThat(afterSend.getBody().get("expiresAt")).isNotNull();

        runWorker();
        verify(mailSender, never()).send(any(MimeMessagePreparator.class));
        assertThat(invitationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Expired invitation: the next save queues a new one")
    void expiredGetsANewOne() {
        invite(EMAIL);
        jdbcTemplate.update("UPDATE orcid_updater.invitation SET expires_at = now() - interval '1 minute'");

        final var response = invite(EMAIL);

        assertThat(response.getBody()).containsEntry("emailQueued", true);
        assertThat(invitationCount()).isEqualTo(2);
    }

    /** What Spring reports when the mail server rejects the recipient at RCPT TO. */
    private static MailSendException addressRejected() throws Exception {
        final var rejected = new SendFailedException("Invalid Addresses",
                new SendFailedException("550 5.1.1 <" + EMAIL + ">: Recipient address rejected"),
                new Address[0], new Address[0], new Address[]{new InternetAddress(EMAIL)});
        return new MailSendException(Map.of(new Object(), rejected));
    }

    private int consecutiveFailures() {
        return jdbcTemplate.queryForObject(
                "SELECT consecutive_failures FROM orcid_updater.invitation_send_health", Integer.class);
    }

    @Test
    @DisplayName("Mail server unreachable: the invitation keeps waiting, tried again after the retry interval, one service failure")
    void mailFailureRetried() {
        doThrow(new MailSendException("Mail server connection failed", new java.net.ConnectException("refused")))
                .when(mailSender).send(any(MimeMessagePreparator.class));
        PAGE_BUILT.set(true);

        final var response = invite(EMAIL);
        runWorker();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        final var row = invitationRow();
        assertThat(row.get("sent_at")).isNull();
        assertThat(row.get("token_hash")).isNull();
        assertThat(row.get("send_failed_at")).isNull();
        assertThat(row.get("email_encrypted")).isNotNull();
        final var item = jdbcTemplate.queryForMap(
                "SELECT next_attempt_at, attempts, failed_at FROM orcid_updater.work_item WHERE kind = 'INVITATION_SEND'");
        assertThat(((java.sql.Timestamp) item.get("next_attempt_at")).toInstant())
                .isCloseTo(Instant.now().plus(Duration.ofMinutes(15)), within(Duration.ofMinutes(1)));
        assertThat(item).containsEntry("attempts", 0).containsEntry("failed_at", null);
        assertThat(consecutiveFailures()).isEqualTo(1);
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AWAITING_AUTHENTICATION);

        reset(mailSender);
        runWorker();

        assertThat(sentText()).contains(RAID_URL);
        assertThat(consecutiveFailures()).isZero();
    }

    @Test
    @DisplayName("Address rejected: AUTHENTICATION_FAILED, address deleted, status pushed, not retried, no service failure")
    void addressRejectedFails() throws Exception {
        doThrow(addressRejected()).when(mailSender).send(any(MimeMessagePreparator.class));
        PAGE_BUILT.set(true);
        invite(EMAIL);

        runWorker();

        final var row = invitationRow();
        assertThat(row.get("send_failed_at")).isNotNull();
        assertThat(row.get("sent_at")).isNull();
        assertThat(row.get("email_encrypted")).isNull();
        assertThat(workItems()).containsExactly("STATUS");
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AUTHENTICATION_FAILED);
        assertThat(consecutiveFailures()).isZero();

        runWorker();
        verify(raidServiceClient, atLeastOnce())
                .updateContributorStatus(ORCID_ID, ContributorStatus.AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("Invited again after a rejected address: a new invitation is queued and the status is waiting again")
    void inviteAgainAfterFailure() throws Exception {
        doThrow(addressRejected()).when(mailSender).send(any(MimeMessagePreparator.class));
        PAGE_BUILT.set(true);
        invite(EMAIL);
        runWorker();
        reset(mailSender);

        final var response = invite("corrected@example.edu");

        assertThat(response.getBody()).containsEntry("emailQueued", true);
        assertThat(invitationCount()).isEqualTo(2);
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AWAITING_AUTHENTICATION);
    }

    @Test
    @DisplayName("Invitation expires before its email could be sent: AUTHENTICATION_FAILED")
    void expiresUnsent() {
        invite(EMAIL);
        jdbcTemplate.update("UPDATE orcid_updater.invitation SET expires_at = now() - interval '1 minute'");

        workProcessor.processDue();

        assertThat(invitationRow().get("send_failed_at")).isNotNull();
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("Sent invitation expires unused: UNAUTHENTICATED, not failed")
    void expiresSent() {
        invite(EMAIL);
        PAGE_BUILT.set(true);
        runWorker();
        jdbcTemplate.update("UPDATE orcid_updater.invitation SET expires_at = now() - interval '1 minute'");

        workProcessor.processDue();

        assertThat(invitationRow().get("send_failed_at")).isNull();
        assertThat(statusService.statusOf(ORCID_ID)).isEqualTo(ContributorStatus.UNAUTHENTICATED);
    }

    @Test
    @DisplayName("Five service failures in a row: health DOWN, liveness and readiness still UP; the next accepted email clears it")
    void alertsAfterConsecutiveFailures() {
        doThrow(new MailSendException("Mail server connection failed", new java.net.ConnectException("refused")))
                .when(mailSender).send(any(MimeMessagePreparator.class));
        PAGE_BUILT.set(true);
        invite(EMAIL);

        for (var attempt = 1; attempt <= 4; attempt++) {
            runWorker();
        }
        assertThat(restTemplate.getForEntity("/actuator/health", Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        runWorker();

        assertThat(consecutiveFailures()).isEqualTo(5);
        final var health = restTemplate.getForEntity("/actuator/health", Map.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(health.getBody()).containsEntry("status", "DOWN");
        assertThat(restTemplate.getForEntity("/actuator/health/liveness", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity("/actuator/health/readiness", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        reset(mailSender);
        runWorker();

        assertThat(restTemplate.getForEntity("/actuator/health", Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("Researcher who chose Remember me: their iD comes back, no email, nothing recorded")
    void consentedMatch() {
        final var authenticatedId = "https://orcid.org/0000-0001-5109-3700";
        jdbcTemplate.update("INSERT INTO orcid_updater.researcher (orcid_id, email_hash, consented_at) VALUES (?, ?, now())",
                authenticatedId, emailHasher.hash(EMAIL));

        final var response = invite("RESEARCHER@example.edu");

        assertThat(response.getBody()).containsEntry("contributorId", authenticatedId)
                .containsEntry("status", "AUTHENTICATED").containsEntry("emailQueued", false);
        verify(mailSender, never()).send(any(MimeMessagePreparator.class));
        assertThat(invitationCount()).isZero();
    }

    @Test
    @DisplayName("Two saves at the same moment: one row, one email")
    void concurrentSaves() throws Exception {
        final var start = new CountDownLatch(1);
        final Callable<ResponseEntity<Map>> save = () -> {
            start.await();
            return invite(EMAIL);
        };
        final var executor = Executors.newFixedThreadPool(2);
        try {
            final var first = executor.submit(save);
            final var second = executor.submit(save);
            start.countDown();

            assertThat(List.of(first.get().getStatusCode(), second.get().getStatusCode()))
                    .containsOnly(HttpStatus.OK);
        } finally {
            executor.shutdownNow();
        }

        PAGE_BUILT.set(true);
        runWorker();
        verify(mailSender, times(1)).send(any(MimeMessagePreparator.class));
        assertThat(invitationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("A sent invitation always has a token, and never keeps the address")
    void sentConstraints() {
        invite(EMAIL);

        final var noToken = org.assertj.core.api.Assertions.catchThrowable(() ->
                jdbcTemplate.update("UPDATE orcid_updater.invitation SET sent_at = now(), email_encrypted = NULL"));
        final var keepsAddress = org.assertj.core.api.Assertions.catchThrowable(() ->
                jdbcTemplate.update("UPDATE orcid_updater.invitation SET sent_at = now(), token_hash = '\\x01'"));

        assertThat(noToken).hasMessageContaining("invitation_sent_has_token");
        assertThat(keepsAddress).hasMessageContaining("invitation_sent_forgets_email");
    }

    @Test
    @DisplayName("A failed invitation never keeps the address; a sent one can fail later (a bounce)")
    void failedConstraint() {
        invite(EMAIL);

        final var keepsAddress = org.assertj.core.api.Assertions.catchThrowable(() ->
                jdbcTemplate.update("UPDATE orcid_updater.invitation SET send_failed_at = now()"));

        assertThat(keepsAddress).hasMessageContaining("invitation_failed_forgets_email");
        assertThat(jdbcTemplate.update("UPDATE orcid_updater.invitation SET email_encrypted = NULL, sent_at = now(), "
                + "token_hash = '\\x01', send_failed_at = now()")).isEqualTo(1);
    }

    @Test
    @DisplayName("The consent constraint stops a fingerprint being stored without a consent time")
    void consentConstraint() {
        final var thrown = org.assertj.core.api.Assertions.catchThrowable(() -> jdbcTemplate.update(
                "INSERT INTO orcid_updater.researcher (orcid_id, email_hash) VALUES (?, ?)", ORCID_ID, new byte[]{1}));

        assertThat(thrown).hasMessageContaining("researcher_consent_recorded");
    }
}
