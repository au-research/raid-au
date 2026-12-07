package au.org.raid.orcidupdater;

import au.org.raid.orcidupdater.crypto.EmailHasher;
import au.org.raid.orcidupdater.crypto.InvitationLinkToken;
import au.org.raid.orcidupdater.crypto.LinkCipher;
import au.org.raid.orcidupdater.crypto.TokenCipher;
import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.raidapi.RaidSummary;
import au.org.raid.orcidupdater.signin.OrcidEmailReader;
import au.org.raid.orcidupdater.signin.OrcidOAuthClient;
import au.org.raid.orcidupdater.signin.OrcidOAuthClient.OrcidSignIn;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The researcher endpoints and ORCID sign-in against a real PostgreSQL. Only ORCID's token
 * exchange and email read are stubbed; the endpoints, OAuth state, transactions and encryption
 * are real.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("ORCID sign-in flow")
class SignInFlowIntTest {
    private static final String TYPED_ID = "https://orcid.org/0000-0002-1825-0097";
    private static final String OTHER_ID = "https://sandbox.orcid.org/0000-0001-5109-3700";
    private static final String EMAIL = "researcher@example.edu";
    private static final RaidSummary RAID = new RaidSummary("10.82841/86bf1b6c", "Coral reef resilience",
            "Reef Research Institute", List.of(TYPED_ID));

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.8")
            .withDatabaseName("orcid_updater").withUsername("orcid_updater").withPassword("supersecret");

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
        // these tests drive the work queue themselves, or not at all
        registry.add("orcid-updater.work.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private InvitationRepository invitationRepository;
    @Autowired
    private EmailHasher emailHasher;
    @Autowired
    private LinkCipher linkCipher;
    @Autowired
    private TokenCipher tokenCipher;
    @Autowired
    private ObjectMapper objectMapper;

    @MockitoSpyBean
    private OrcidOAuthClient orcidOAuthClient;
    @MockitoBean
    private JwtDecoder jwtDecoder;
    @MockitoBean
    private OrcidEmailReader emailReader;

    private String link;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM orcid_updater.oauth_state");
        jdbcTemplate.update("DELETE FROM orcid_updater.work_item");
        jdbcTemplate.update("DELETE FROM orcid_updater.invitation");
        jdbcTemplate.update("DELETE FROM orcid_updater.researcher");
        link = invite(TYPED_ID, EMAIL);
        signsInAs(TYPED_ID);
    }

    /** Registers an invitation the way POST /invitations does and returns the link token. */
    private String invite(final String orcidId, final String email) {
        final var token = InvitationLinkToken.issue(emailHasher.hash(email), linkCipher);
        final var now = Instant.now();
        invitationRepository.insert(UUID.randomUUID(), token.lookupHash(), orcidId, RAID, now, now.plus(Duration.ofDays(14)));
        return token.encode();
    }

    private void signsInAs(final String orcidId) {
        doReturn(new OrcidSignIn(orcidId, "access-token-" + orcidId, "refresh-token-" + orcidId,
                "/read-limited /activities/update")).when(orcidOAuthClient).exchange(anyString());
    }

    /** The app's "Authenticate with ORCID" call; returns the state ORCID would send back. */
    private String startSignIn(final String token, final boolean rememberMe) throws Exception {
        final var url = JsonPath.<String>read(mockMvc.perform(post("/invitations/" + token + "/authentications")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"rememberMe\":" + rememberMe + "}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.authorisationUrl");
        assertThat(url).startsWith("https://sandbox.orcid.org/oauth/authorize?")
                .contains("redirect_uri=https://app.example.org/orcid/callback");
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
    }

    /** The app passing on what ORCID added to its redirect URI. */
    private String complete(final String state, final String code, final String error, final int expectedStatus)
            throws Exception {
        final var body = new LinkedHashMap<String, String>();
        body.put("state", state);
        body.put("code", code);
        body.put("error", error);
        return mockMvc.perform(post("/authentications").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsString();
    }

    private String callback(final String state, final String code, final int expectedStatus) throws Exception {
        return complete(state, code, null, expectedStatus);
    }

    /** What the sign-in asked the background worker to do, as kind:key. */
    private List<String> queued() {
        return jdbcTemplate.queryForList("SELECT kind || ':' || item_key FROM orcid_updater.work_item", String.class);
    }

    private int count(final String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM orcid_updater." + table, Integer.class);
    }

    @Test
    @DisplayName("Get invitation returns the stored title and service point, without anything being sent to ORCID")
    void getInvitation() throws Exception {
        mockMvc.perform(get("/invitations/" + link)).andExpect(status().isOk())
                .andExpect(jsonPath("$.raidTitle").value("Coral reef resilience"))
                .andExpect(jsonPath("$.servicePointName").value("Reef Research Institute"))
                .andExpect(jsonPath("$.orcidId").value(TYPED_ID));
        assertThat(count("oauth_state")).isZero();
    }

    @Test
    @DisplayName("Signs in with Remember me: token encrypted, fingerprint and consent stored, link used up, state gone")
    void rememberMe() throws Exception {
        final var state = startSignIn(link, true);
        assertThat(count("oauth_state")).isEqualTo(1);

        final var result = callback(state, "code-1", 200);
        assertThat(JsonPath.<String>read(result, "$.outcome")).isEqualTo("AUTHENTICATED");
        assertThat(JsonPath.<String>read(result, "$.orcidId")).isEqualTo(TYPED_ID);
        assertThat(JsonPath.<Boolean>read(result, "$.remembered")).isTrue();
        assertThat(result).doesNotContain("access-token", "refresh-token");

        final var row = jdbcTemplate.queryForMap(
                "SELECT access_token, refresh_token, scope, email_hash, consented_at FROM orcid_updater.researcher WHERE orcid_id = ?",
                TYPED_ID);
        assertThat(tokenCipher.decrypt((byte[]) row.get("access_token"), TYPED_ID)).isEqualTo("access-token-" + TYPED_ID);
        assertThat(tokenCipher.decrypt((byte[]) row.get("refresh_token"), TYPED_ID)).isEqualTo("refresh-token-" + TYPED_ID);
        assertThat(row.get("scope")).isEqualTo("/read-limited /activities/update");
        assertThat((byte[]) row.get("email_hash")).isEqualTo(emailHasher.hash(EMAIL));
        assertThat(row.get("consented_at")).isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT authenticated_orcid_id FROM orcid_updater.invitation WHERE used_at IS NOT NULL", String.class))
                .isEqualTo(TYPED_ID);
        assertThat(count("oauth_state")).isZero();
        // the worker pushes AUTHENTICATED and writes the RAiD
        assertThat(queued()).containsExactlyInAnyOrder("STATUS:" + TYPED_ID, "RAID_SYNC:" + RAID.handle());

        // the link is used up, and the callback can't be replayed
        mockMvc.perform(get("/invitations/" + link)).andExpect(status().isGone());
        callback(state, "code-1", 400);
    }

    @Test
    @DisplayName("Signs in without Remember me: no fingerprint stored")
    void withoutRememberMe() throws Exception {
        callback(startSignIn(link, false), "code-1", 200);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT email_hash IS NULL AND consented_at IS NULL FROM orcid_updater.researcher WHERE orcid_id = ?",
                Boolean.class, TYPED_ID)).isTrue();
    }

    @Test
    @DisplayName("ORCID returns a different iD with the invited email verified on it: the typed iD is replaced")
    void differentId() throws Exception {
        signsInAs(OTHER_ID);
        // any case and spacing: compared as fingerprints of the normalised address
        when(emailReader.verifiedEmails(OTHER_ID, "access-token-" + OTHER_ID))
                .thenReturn(List.of("other@example.org", " Researcher@Example.EDU "));

        final var result = callback(startSignIn(link, true), "code-1", 200);
        assertThat(JsonPath.<String>read(result, "$.orcidId")).isEqualTo(OTHER_ID);
        assertThat(JsonPath.<String>read(result, "$.typedOrcidId")).isEqualTo(TYPED_ID);
        assertThat(JsonPath.<Boolean>read(result, "$.heldForMinter")).isFalse();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT hold_expires_at IS NULL FROM orcid_updater.invitation WHERE orcid_id = ?", Boolean.class, TYPED_ID))
                .isTrue();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT authenticated_orcid_id FROM orcid_updater.invitation WHERE orcid_id = ?", String.class, TYPED_ID))
                .isEqualTo(OTHER_ID);
        assertThat(jdbcTemplate.queryForList("SELECT orcid_id FROM orcid_updater.researcher", String.class))
                .containsExactly(OTHER_ID);
        // the typed iD is replaced on the RAiD first; that work then queues the signed-in iD's status
        // and the RAiD sync
        final var invitationId = jdbcTemplate.queryForObject(
                "SELECT id FROM orcid_updater.invitation WHERE orcid_id = ?", java.util.UUID.class, TYPED_ID);
        assertThat(queued()).containsExactlyInAnyOrder("ID_REPLACEMENT:" + invitationId, "STATUS:" + TYPED_ID);

        // the RAiD API learns which iD to put in place of the typed one
        mockMvc.perform(get("/contributors/status").param("id", TYPED_ID).header("X-Api-Key", "int-test-api-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AUTHENTICATED"))
                .andExpect(jsonPath("$.authenticatedId").value(OTHER_ID));
    }

    @Test
    @DisplayName("ORCID returns a different iD without the invited email: held, the typed iD shows MISMATCHED_ID")
    void differentIdHeld() throws Exception {
        signsInAs(OTHER_ID);
        when(emailReader.verifiedEmails(any(), any())).thenReturn(List.of("someone-else@example.org"));

        final var result = callback(startSignIn(link, true), "code-1", 200);

        assertThat(JsonPath.<Boolean>read(result, "$.heldForMinter")).isTrue();
        assertThat(JsonPath.<Boolean>read(result, "$.remembered")).isFalse();
        final var hold = jdbcTemplate.queryForMap(
                "SELECT authenticated_orcid_id, used_at, hold_expires_at, hold_ended_at FROM orcid_updater.invitation"
                        + " WHERE orcid_id = ?", TYPED_ID);
        assertThat(hold.get("authenticated_orcid_id")).isEqualTo(OTHER_ID);
        assertThat(((java.sql.Timestamp) hold.get("hold_expires_at")).toInstant())
                .isCloseTo(Instant.now().plus(Duration.ofDays(14)), within(1, ChronoUnit.MINUTES));
        assertThat(hold.get("hold_ended_at")).isNull();
        // the token is kept, so the minter accepting the iD needs no new sign-in; no consent is
        assertThat(jdbcTemplate.queryForObject(
                "SELECT access_token IS NOT NULL AND email_hash IS NULL FROM orcid_updater.researcher WHERE orcid_id = ?",
                Boolean.class, OTHER_ID)).isTrue();
        // nothing replaced: only the typed iD's status is pushed, now MISMATCHED_ID
        assertThat(queued()).containsExactly("STATUS:" + TYPED_ID);

        // the RAiD API is not told to replace the typed iD
        mockMvc.perform(get("/contributors/status").param("id", TYPED_ID).header("X-Api-Key", "int-test-api-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("MISMATCHED_ID"))
                .andExpect(jsonPath("$.authenticatedId").doesNotExist());
    }

    @Test
    @DisplayName("The email read fails: held, never replaced")
    void emailReadFails() throws Exception {
        signsInAs(OTHER_ID);
        when(emailReader.verifiedEmails(any(), any())).thenThrow(new OrcidEmailReader.EmailReadException("ORCID email read returned 503"));

        final var result = callback(startSignIn(link, false), "code-1", 200);

        assertThat(JsonPath.<Boolean>read(result, "$.heldForMinter")).isTrue();
        assertThat(queued()).containsExactly("STATUS:" + TYPED_ID);
    }

    @Test
    @DisplayName("The invited fingerprint is removed with the sign-in state, whatever the outcome")
    void invitedFingerprintNotKept() throws Exception {
        signsInAs(OTHER_ID);
        when(emailReader.verifiedEmails(any(), any())).thenReturn(List.of());
        final var state = startSignIn(link, false);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT invited_email_hash IS NOT NULL AND email_hash IS NULL FROM orcid_updater.oauth_state", Boolean.class))
                .isTrue();

        callback(state, "code-1", 200);

        assertThat(count("oauth_state")).isZero();
    }

    @Test
    @DisplayName("Declines at ORCID: nothing stored, the link still works")
    void declined() throws Exception {
        final var state = startSignIn(link, true);

        assertThat(JsonPath.<String>read(complete(state, null, "access_denied", 200), "$.outcome")).isEqualTo("DECLINED");

        verify(orcidOAuthClient, never()).exchange(anyString());
        assertThat(count("researcher")).isZero();
        assertThat(count("oauth_state")).isZero();
        assertThat(queued()).isEmpty();
        mockMvc.perform(get("/invitations/" + link)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("State that matches no sign-in: 400 and nothing stored")
    void forgedState() throws Exception {
        startSignIn(link, true);

        callback("forged-state", "code-1", 400);

        verify(orcidOAuthClient, never()).exchange(anyString());
        assertThat(count("researcher")).isZero();
    }

    @Test
    @DisplayName("Sign-in older than the timeout: 400 and nothing stored")
    void expiredState() throws Exception {
        final var state = startSignIn(link, false);
        jdbcTemplate.update("UPDATE orcid_updater.oauth_state SET expires_at = now() - interval '1 second'");

        callback(state, "code-1", 400);

        assertThat(count("researcher")).isZero();
    }

    @Test
    @DisplayName("Two clicks then two callbacks: the first authenticates, the second finds the link used")
    void doubleSubmit() throws Exception {
        final var first = startSignIn(link, false);
        final var second = startSignIn(link, false);

        callback(first, "code-1", 200);
        assertThat(JsonPath.<String>read(callback(second, "code-2", 410), "$.code")).isEqualTo("INVITATION_USED");
        assertThat(count("researcher")).isEqualTo(1);
    }

    @Test
    @DisplayName("Latest consent wins: one email fingerprint belongs to one researcher")
    void latestConsentWins() throws Exception {
        callback(startSignIn(link, true), "code-1", 200);

        signsInAs(OTHER_ID);
        callback(startSignIn(invite(OTHER_ID, EMAIL), true), "code-2", 200);

        assertThat(jdbcTemplate.queryForList("SELECT orcid_id FROM orcid_updater.researcher WHERE email_hash IS NOT NULL",
                String.class)).containsExactly(OTHER_ID);
        assertThat(count("researcher")).isEqualTo(2);
    }

    @Test
    @DisplayName("Signing in again without Remember me keeps an earlier consent")
    void earlierConsentKept() throws Exception {
        callback(startSignIn(link, true), "code-1", 200);

        callback(startSignIn(invite(TYPED_ID, EMAIL), false), "code-2", 200);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT email_hash IS NOT NULL FROM orcid_updater.researcher WHERE orcid_id = ?", Boolean.class, TYPED_ID))
                .isTrue();
    }
}
