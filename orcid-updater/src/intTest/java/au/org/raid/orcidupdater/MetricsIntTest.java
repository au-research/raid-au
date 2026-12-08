package au.org.raid.orcidupdater;

import au.org.raid.orcidupdater.invitation.InvitationRepository;
import au.org.raid.orcidupdater.invitation.SendHealthMonitor;
import au.org.raid.orcidupdater.orcid.OrcidEntryRepository;
import au.org.raid.orcidupdater.orcid.OrcidMemberClient;
import au.org.raid.orcidupdater.orcid.RorClient;
import au.org.raid.orcidupdater.raidapi.RaidApiUnavailableException;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient.PatchOutcome;
import au.org.raid.orcidupdater.raidapi.RaidServiceClient.VersionedRaid;
import au.org.raid.orcidupdater.raidapi.RaidSummary;
import au.org.raid.orcidupdater.work.WorkProcessor;
import au.org.raid.orcidupdater.work.WorkQueue;
import au.org.raid.orcidupdater.work.WorkRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * The meters operators alert on, against a real PostgreSQL: each changes when its failure
 * happens. The gauges are read from the database, as a scrape reads them. The RAiD API, ORCID and
 * ROR are stubbed.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// tests turn metrics export off by default; this turns it back on, as in production
@AutoConfigureObservability(tracing = false)
@DisplayName("Metrics")
class MetricsIntTest {
    private static final String HANDLE = "10.82841/86bf1b6c";
    private static final String TYPED = "https://orcid.org/0000-0002-1825-0097";
    private static final String SIGNED_IN = "https://orcid.org/0000-0001-5109-3700";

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
        registry.add("orcid-updater.registration-agency-name", () -> "Example RA");
        registry.add("orcid-updater.invitation.alert-threshold", () -> "3");
        // one attempt, so an unreachable RAiD API fails the item straight away
        registry.add("orcid-updater.work.max-attempts", () -> "1");
        // the tests call the processor themselves
        registry.add("orcid-updater.work.enabled", () -> "false");
    }

    @Autowired
    private MeterRegistry meterRegistry;
    @Autowired
    private WorkQueue workQueue;
    @Autowired
    private WorkProcessor processor;
    @Autowired
    private OrcidEntryRepository orcidEntryRepository;
    @Autowired
    private InvitationRepository invitationRepository;
    @Autowired
    private SendHealthMonitor sendHealthMonitor;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private WorkRepository workRepository;
    @MockitoBean
    private RaidServiceClient raidServiceClient;
    @MockitoBean
    private OrcidMemberClient orcid;
    @MockitoBean
    private RorClient rorClient;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM orcid_updater.work_item");
        jdbcTemplate.update("DELETE FROM orcid_updater.orcid_entry");
        jdbcTemplate.update("DELETE FROM orcid_updater.invitation");
    }

    private double gauge(final String name, final String kind) {
        return meterRegistry.get(name).tag("kind", kind).gauge().value();
    }

    private double gauge(final String name) {
        return meterRegistry.get(name).gauge().value();
    }

    private double counter(final String name, final String... tags) {
        return meterRegistry.get(name).tags(tags).counter().count();
    }

    @Test
    @DisplayName("An item that runs out of attempts raises work.failed for its kind")
    void failedItem() {
        when(raidServiceClient.updateContributorStatus(eq(TYPED), any()))
                .thenThrow(new RaidApiUnavailableException("RAiD API unreachable"));
        assertThat(gauge("orcid.updater.work.failed", "STATUS")).isZero();

        workQueue.requestStatus(TYPED);
        processor.processDue();

        assertThat(gauge("orcid.updater.work.failed", "STATUS")).isEqualTo(1);
        assertThat(gauge("orcid.updater.work.failed", "RAID_SYNC")).isZero();

        // requested again: it is retried, so no longer failed
        workQueue.requestStatus(TYPED);
        assertThat(gauge("orcid.updater.work.failed", "STATUS")).isZero();
    }

    @Test
    @DisplayName("An unclaimed item due longer ago than the overdue setting raises work.overdue; a claim clears it")
    void overdueItem() {
        final var now = Instant.now();
        workRepository.request(WorkRepository.Kind.RAID_SYNC, HANDLE, now.minus(1, ChronoUnit.HOURS));
        workRepository.request(WorkRepository.Kind.RAID_SYNC, "10.82841/due-now", now);

        assertThat(gauge("orcid.updater.work.overdue", "RAID_SYNC")).isEqualTo(1);
        assertThat(gauge("orcid.updater.work.overdue", "STATUS")).isZero();

        workRepository.claimDue(now, now.plus(5, ChronoUnit.MINUTES), 10);

        assertThat(gauge("orcid.updater.work.overdue", "RAID_SYNC")).as("being worked on").isZero();
    }

    @Test
    @DisplayName("A failed ORCID write raises orcid.write.failed; a later success clears it")
    void failedOrcidWrite() {
        assertThat(gauge("orcid.updater.orcid.write.failed")).isZero();

        orcidEntryRepository.recordFailure(TYPED, HANDLE, "ORCID returned 500", Instant.now());

        assertThat(gauge("orcid.updater.orcid.write.failed")).isEqualTo(1);

        orcidEntryRepository.recordSuccess(TYPED, HANDLE, 1234L, Instant.now());

        assertThat(gauge("orcid.updater.orcid.write.failed")).isZero();
    }

    @Test
    @DisplayName("An iD replacement the RAiD API refuses is counted as REJECTED")
    void refusedIdReplacement() throws Exception {
        final var invitationId = UUID.randomUUID();
        final var now = Instant.now();
        InvitationFixtures.insertSent(invitationRepository, invitationId, new byte[32], TYPED,
                new RaidSummary(HANDLE, "Coral reef resilience", "Reef Research Institute", List.of(TYPED),
                        "https://raid.org/" + HANDLE, true),
                now, now.plus(14, ChronoUnit.DAYS));
        invitationRepository.markUsed(invitationId, SIGNED_IN, now);
        when(raidServiceClient.findRaidForUpdate(HANDLE)).thenReturn(Optional.of(new VersionedRaid(
                new ObjectMapper().readTree("""
                        {"identifier": {"id": "https://raid.org/%s", "version": 2},
                         "contributor": [{"id": "%s", "schemaUri": "https://orcid.org/", "position": [], "role": []}]}
                        """.formatted(HANDLE, TYPED)), "\"2\"")));
        when(raidServiceClient.patchContributors(eq(HANDLE), any(), eq("\"2\""))).thenReturn(PatchOutcome.REJECTED);
        final var before = counter("orcid.updater.id.replacements", "outcome", "REJECTED");

        workQueue.requestIdReplacement(invitationId);
        processor.processDue();

        assertThat(counter("orcid.updater.id.replacements", "outcome", "REJECTED")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("A failed poll is counted in work.poll.failures, and the next poll runs")
    void failedPoll() {
        final var before = counter("orcid.updater.work.poll.failures");
        doThrow(new DataAccessResourceFailureException("database down"))
                .doCallRealMethod()
                .when(workRepository).requestStatusForExpiredInvitations(any());

        processor.poll();

        assertThat(counter("orcid.updater.work.poll.failures")).isEqualTo(before + 1);

        processor.poll();

        assertThat(counter("orcid.updater.work.poll.failures")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("Invitation send service failures raise the consecutive-failures gauge; a send resets it")
    void invitationSendFailures() {
        sendHealthMonitor.sent();
        final var failuresBefore = counter("orcid.updater.invitation.sends", "outcome", "service_failure");
        assertThat(gauge("orcid.updater.invitation.send.consecutive.failures")).isZero();

        sendHealthMonitor.serviceFailure("mail server unreachable");
        sendHealthMonitor.serviceFailure("mail server unreachable");
        sendHealthMonitor.serviceFailure("mail server unreachable");

        assertThat(gauge("orcid.updater.invitation.send.consecutive.failures")).isEqualTo(3);
        assertThat(counter("orcid.updater.invitation.sends", "outcome", "service_failure"))
                .isEqualTo(failuresBefore + 3);

        sendHealthMonitor.sent();

        assertThat(gauge("orcid.updater.invitation.send.consecutive.failures")).isZero();
    }
}
