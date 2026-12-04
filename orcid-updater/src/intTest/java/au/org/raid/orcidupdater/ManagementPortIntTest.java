package au.org.raid.orcidupdater;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The updater with a separate management port, as an RA runs it to collect metrics: Prometheus
 * metrics and health are served there with no credential, and the public port serves neither,
 * only the probes.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
// tests turn metrics export off by default; this turns it back on, as in production
@AutoConfigureObservability(tracing = false)
@DisplayName("Management port")
class ManagementPortIntTest {
    private static final Pattern ORCID_ID = Pattern.compile("\\d{4}-\\d{4}-\\d{4}-\\d{3}[\\dX]");
    private static final Pattern EMAIL = Pattern.compile("[^\\s\"]+@[^\\s\"]+\\.[a-z]{2,}");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.8")
            .withDatabaseName("orcid_updater")
            .withUsername("orcid_updater")
            .withPassword("supersecret");

    @DynamicPropertySource
    static void properties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        // the setting an RA uses; 0 picks a free port
        registry.add("ORCID_UPDATER_MANAGEMENT_PORT", () -> "0");
        registry.add("orcid-updater.work.enabled", () -> "false");
        registry.add("orcid-updater.orcid.client-id", () -> "APP-TEST");
        registry.add("orcid-updater.orcid.client-secret", () -> "test");
        registry.add("orcid-updater.orcid.client-name", () -> "ARDC RAiD Service");
        registry.add("orcid-updater.orcid.base-url", () -> "https://sandbox.orcid.org");
        registry.add("orcid-updater.orcid.api-url", () -> "https://api.sandbox.orcid.org/v3.0");
        registry.add("orcid-updater.raid-api.base-url", () -> "http://localhost:1");
        registry.add("orcid-updater.keycloak.issuer-uri", () -> "http://localhost:1/realms/raid");
        registry.add("orcid-updater.mail.host", () -> "localhost");
        registry.add("orcid-updater.mail.from", () -> "orcid-updater@example.org");
        registry.add("orcid-updater.email-hash-secret", () -> "test");
        registry.add("orcid-updater.token-encryption-key", () -> "int-test-token-encryption-key-32-chars");
        registry.add("orcid-updater.link-encryption-key", () -> "int-test-link-encryption-key-32-chars");
        registry.add("orcid-updater.api-key", () -> "int-test-api-key");
        registry.add("orcid-updater.app-base-url", () -> "http://localhost:7080");
        registry.add("orcid-updater.contact-email", () -> "privacy@example.org");
        registry.add("orcid-updater.registration-agency-name", () -> "Example RA");
    }

    @LocalServerPort
    private int serverPort;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private TestRestTemplate restTemplate;

    private String management(final String path) {
        return "http://localhost:" + managementPort + path;
    }

    private String publicPort(final String path) {
        return "http://localhost:" + serverPort + path;
    }

    @Test
    @DisplayName("Prometheus metrics on the management port: the updater's meters, with no credential")
    void prometheus() {
        final var response = restTemplate.getForEntity(management("/actuator/prometheus"), String.class);

        assertThat(managementPort).isNotEqualTo(serverPort);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody())
                .contains("orcid_updater_invitation_sends_total{outcome=\"sent\"} 0.0")
                .contains("orcid_updater_invitation_sends_total{outcome=\"bounced_on_policy\"} 0.0")
                .contains("orcid_updater_invitation_send_consecutive_failures ")
                .contains("orcid_updater_id_replacements_total{outcome=\"REPLACED\"} 0.0")
                .contains("orcid_updater_work_failed{kind=\"STATUS\"} 0.0")
                .contains("orcid_updater_work_overdue{kind=\"INVITATION_SEND\"} 0.0")
                .contains("orcid_updater_orcid_write_failed 0.0")
                .contains("orcid_updater_work_poll_failures_total 0.0");
    }

    @Test
    @DisplayName("No metric names or tags an ORCID iD or an email address")
    void noPersonalData() {
        final var body = restTemplate.getForEntity(management("/actuator/prometheus"), String.class).getBody();

        assertThat(ORCID_ID.matcher(body).find()).as("ORCID iD in metrics").isFalse();
        assertThat(EMAIL.matcher(body).find()).as("email address in metrics").isFalse();
    }

    @Test
    @DisplayName("Health on the management port")
    void managementHealth() {
        final var response = restTemplate.getForEntity(management("/actuator/health"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    @DisplayName("The public port serves no metrics and no actuator, only the probes")
    void publicPort() {
        assertThat(restTemplate.getForEntity(publicPort("/actuator/prometheus"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(restTemplate.getForEntity(publicPort("/actuator/health"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.getForEntity(publicPort("/livez"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity(publicPort("/readyz"), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("The management port serves only the actuator, not the updater's API")
    void managementPortServesNoApi() {
        final var response = restTemplate.getForEntity(management("/.well-known/jwks.json"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
