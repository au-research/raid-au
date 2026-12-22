package au.org.raid.iam.inttest.serviceaccount;

import au.org.raid.iam.inttest.KeycloakNode;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.Network;
import au.org.raid.iam.inttest.TestImages;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * The boot-time admin API scope, checked against a real Keycloak and real issued tokens.
 *
 * <p>The shipped realm gives {@code integration-test-client} realm-management roles but not the
 * {@code kc-admin-api} scope, so the first boot proves the hook adds it. The test then takes the scope away, as
 * Keycloak's own upgrade leaves an existing realm, and restarts Keycloak on the same Postgres to see it come back.
 * Tests run in order because they restart Keycloak and change the realm.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AdminApiScopeIntegrationTest {

    private static final String CLIENT = "integration-test-client";
    private static final String SCOPE = "kc-admin-api";

    private static Network network;
    private static PostgreSQLContainer<?> postgres;
    private static KeycloakNode keycloak;

    @BeforeAll
    static void startKeycloak() {
        network = Network.newNetwork();
        postgres = new PostgreSQLContainer<>(TestImages.POSTGRES)
                .withNetwork(network).withNetworkAliases("postgres")
                .withDatabaseName("keycloak").withUsername("keycloak").withPassword("keycloak");
        postgres.start();
        keycloak = startNode();
    }

    private static KeycloakNode startNode() {
        return KeycloakNode.builder()
                .postgres(network, null, "jdbc:postgresql://postgres:5432/keycloak", "keycloak", "keycloak")
                // Embedded mode keeps the harvest client's boot hook off the network.
                .env("RAID_FEDERATION_HARVEST_USE_JWKS_URL", "false")
                .start();
    }

    private static void restart() {
        keycloak.stop();
        keycloak = startNode();
    }

    @AfterAll
    static void stopAll() {
        if (keycloak != null) keycloak.stop();
        if (postgres != null) postgres.stop();
        if (network != null) network.close();
    }

    // --- helpers ------------------------------------------------------------------------------

    private static String clientUuid() {
        final var clients = keycloak.adminGet("/raid/clients?clientId=" + CLIENT).body();
        assertThat(clients.size(), is(1));
        return clients.get(0).get("id").asText();
    }

    private static String scopeId() {
        for (final var scope : keycloak.adminGet("/raid/client-scopes").body()) {
            if (SCOPE.equals(scope.get("name").asText())) {
                return scope.get("id").asText();
            }
        }
        throw new IllegalStateException("No " + SCOPE + " client scope in the raid realm");
    }

    private static List<String> scopeNames(final String kind) {
        final var names = new ArrayList<String>();
        keycloak.adminGet("/raid/clients/" + clientUuid() + "/" + kind + "-client-scopes").body()
                .forEach(scope -> names.add(scope.get("name").asText()));
        return names;
    }

    private static String clientToken() {
        final var secret = keycloak.adminGet("/raid/clients/" + clientUuid() + "/client-secret").body()
                .get("value").asText();
        final var response = keycloak.clientCredentials(Map.of("client_id", CLIENT, "client_secret", secret));
        assertThat(response.toString(), response.status(), is(200));
        return response.body().get("access_token").asText();
    }

    private static List<String> tokenScopes(final String token) {
        return Arrays.asList(KeycloakNode.claims(token).path("scope").asText("").split(" "));
    }

    private static int adminApiStatusWithClientToken() {
        return keycloak.adminGetAs("/raid/groups", clientToken()).status();
    }

    private static void assertClientCanCallTheAdminApi() {
        assertThat(scopeNames("default"), hasItem(SCOPE));
        final var token = clientToken();
        assertThat(tokenScopes(token), hasItem(SCOPE));
        final JsonNode audience = KeycloakNode.claims(token).path("aud");
        assertThat(audience.toString(), containsString("/admin/realms/raid"));
        assertThat(adminApiStatusWithClientToken(), is(200));
    }

    // --- first boot: the shipped realm gets the scope -----------------------------------------

    @Test
    @Order(1)
    void firstBootGivesTheClientTheAdminApiScope() {
        assertClientCanCallTheAdminApi();
        assertThat(keycloak.logs(), containsString("added default scope '" + SCOPE + "' to client '" + CLIENT + "'"));
    }

    // --- an upgraded realm without the scope gets it back on restart --------------------------

    @Test
    @Order(2)
    void restartRestoresTheScopeAfterItIsRemoved() {
        assertThat(keycloak.adminDelete("/raid/clients/" + clientUuid() + "/default-client-scopes/" + scopeId())
                .status(), is(204));
        assertThat(scopeNames("default"), not(hasItem(SCOPE)));
        assertThat(adminApiStatusWithClientToken(), is(401));

        restart();

        assertClientCanCallTheAdminApi();
        assertThat(keycloak.logs(), containsString("added default scope '" + SCOPE + "' to client '" + CLIENT + "'"));
    }

    // --- restart again: idempotent ------------------------------------------------------------

    @Test
    @Order(3)
    void secondRestartChangesNothingAndSaysSo() {
        restart();

        assertClientCanCallTheAdminApi();
        final var logs = keycloak.logs();
        assertThat(logs, containsString("client '" + CLIENT + "' already has default scope '" + SCOPE + "'"));
        assertThat(logs, not(containsString("added default scope")));
        // The master realm has no such client, and the hook says so rather than failing.
        assertThat(logs, containsString("realm 'master': client '" + CLIENT + "' not present"));
    }

    // --- an optional scope is made a default scope --------------------------------------------

    @Test
    @Order(4)
    void optionalScopeIsMadeADefaultScope() {
        final var client = clientUuid();
        final var scope = scopeId();
        assertThat(keycloak.adminDelete("/raid/clients/" + client + "/default-client-scopes/" + scope).status(),
                is(204));
        assertThat(keycloak.adminPut("/raid/clients/" + client + "/optional-client-scopes/" + scope, Map.of())
                .status(), is(204));
        assertThat(scopeNames("optional"), hasItem(SCOPE));

        restart();

        assertClientCanCallTheAdminApi();
        assertThat(scopeNames("optional"), not(hasItem(SCOPE)));
        assertThat(keycloak.logs(), containsString("made scope '" + SCOPE + "' a default scope of client '"
                + CLIENT + "' (it was optional)"));
    }
}
