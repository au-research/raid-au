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
import java.util.List;
import java.util.Map;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;

/**
 * The boot-time service account role reset, checked against a real Keycloak and real issued tokens.
 *
 * <p>The shipped realm has neither listed client, so the first boot proves the reset creates
 * nothing. The test then creates both clients the way an operator would, over-grants them roles and
 * a group through the admin API, and restarts Keycloak on the same Postgres to see the reset run.
 * Tests run in order because they restart Keycloak and change the realm.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ServiceAccountRoleResetIntegrationTest {

    private static final String STATIC_CLIENT = "static-page-client";
    private static final String HANDLER_CLIENT = "raid-access-handler";
    private static final String UNLISTED_CLIENT = "some-other-client";
    private static final String SECRET = "integration-test-secret";
    private static final List<String> REMOVED = List.of("operator", "service-point-user");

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

    private static List<String> names(final JsonNode array) {
        final var names = new ArrayList<String>();
        if (array != null) {
            array.forEach(node -> names.add(node.get("name").asText()));
        }
        return names;
    }

    private static List<String> texts(final JsonNode array) {
        final var values = new ArrayList<String>();
        if (array != null) {
            array.forEach(node -> values.add(node.asText()));
        }
        return values;
    }

    private static JsonNode clientNamed(final String clientId) {
        final var clients = keycloak.adminGet("/raid/clients?clientId=" + clientId).body();
        return clients.size() == 1 ? clients.get(0) : null;
    }

    private static String serviceAccountUserId(final String clientId) {
        return keycloak.adminGet("/raid/clients/" + clientNamed(clientId).get("id").asText()
                + "/service-account-user").body().get("id").asText();
    }

    private static JsonNode roleMappings(final String clientId) {
        return keycloak.adminGet("/raid/users/" + serviceAccountUserId(clientId) + "/role-mappings").body();
    }

    private static List<String> realmRoles(final String clientId) {
        return names(roleMappings(clientId).get("realmMappings"));
    }

    private static int clientRoleMappingCount(final String clientId) {
        final var clientMappings = roleMappings(clientId).get("clientMappings");
        return clientMappings == null ? 0 : clientMappings.size();
    }

    private static int groupCount(final String clientId) {
        return keycloak.adminGet("/raid/users/" + serviceAccountUserId(clientId) + "/groups").body().size();
    }

    private static void createServiceAccountClient(final String clientId) {
        final var status = keycloak.adminPost("/raid/clients", Map.of(
                "clientId", clientId,
                "enabled", true,
                "publicClient", false,
                "serviceAccountsEnabled", true,
                "standardFlowEnabled", false,
                "secret", SECRET)).status();
        assertThat(status, is(201));
    }

    private static void grantRealmRoles(final String clientId, final String... roleNames) {
        final var roles = new ArrayList<JsonNode>();
        for (final var name : roleNames) {
            roles.add(keycloak.adminGet("/raid/roles/" + name).body());
        }
        assertThat(keycloak.adminPost("/raid/users/" + serviceAccountUserId(clientId) + "/role-mappings/realm",
                roles).status(), is(204));
    }

    private static void grantClientRole(final String clientId, final String roleClientId, final String roleName) {
        final var roleClient = clientNamed(roleClientId);
        final var role = keycloak.adminGet("/raid/clients/" + roleClient.get("id").asText() + "/roles/" + roleName).body();
        assertThat(keycloak.adminPost("/raid/users/" + serviceAccountUserId(clientId)
                + "/role-mappings/clients/" + roleClient.get("id").asText(), List.of(role)).status(), is(204));
    }

    private static void addToGroup(final String clientId, final String groupName) {
        final var groupId = keycloak.adminGet("/raid/groups?search=" + groupName).body().get(0).get("id").asText();
        assertThat(keycloak.adminPut("/raid/users/" + serviceAccountUserId(clientId) + "/groups/" + groupId,
                Map.of()).status(), is(204));
    }

    private static String clientSecret(final String clientId) {
        return keycloak.adminGet("/raid/clients/" + clientNamed(clientId).get("id").asText() + "/client-secret")
                .body().path("value").asText("");
    }

    private static JsonNode accessToken(final String clientId) {
        final var response = keycloak.clientCredentials(Map.of("client_id", clientId, "client_secret", SECRET));
        assertThat(response.toString(), response.status(), is(200));
        return KeycloakNode.claims(response.body().get("access_token").asText());
    }

    // --- first boot: nothing to reset ---------------------------------------------------------

    @Test
    @Order(1)
    void firstBootCreatesNoClientsWhenTheyAreAbsent() {
        assertThat(clientNamed(STATIC_CLIENT), is(nullValue()));
        assertThat(clientNamed(HANDLER_CLIENT), is(nullValue()));
        assertThat(keycloak.logs(), containsString("client '" + STATIC_CLIENT + "' not present"));
        assertThat(keycloak.logs(), containsString("client '" + HANDLER_CLIENT + "' not present"));
    }

    // --- over-granted clients are reset on restart --------------------------------------------

    @Test
    @Order(2)
    void restartResetsOverGrantedServiceAccountsToTheirAllowedRoles() {
        createServiceAccountClient(STATIC_CLIENT);
        createServiceAccountClient(HANDLER_CLIENT);
        createServiceAccountClient(UNLISTED_CLIENT);
        keycloak.adminPost("/raid/groups", Map.of("name", "extra-group"));
        for (final var client : List.of(STATIC_CLIENT, HANDLER_CLIENT, UNLISTED_CLIENT)) {
            grantRealmRoles(client, "operator", "service-point-user");
            grantClientRole(client, "realm-management", "manage-users");
            addToGroup(client, "extra-group");
        }
        // The static client lacks raid-dumper; the access handler already has its role.
        grantRealmRoles(HANDLER_CLIENT, "raid-access-handler");
        final var staticSecret = clientSecret(STATIC_CLIENT);
        final var handlerSecret = clientSecret(HANDLER_CLIENT);
        assertThat(realmRoles(STATIC_CLIENT), hasItems("operator", "service-point-user"));
        assertThat(clientRoleMappingCount(STATIC_CLIENT), is(1));
        assertThat(groupCount(STATIC_CLIENT), is(1));

        restart();

        assertThat(realmRoles(STATIC_CLIENT), containsInAnyOrder("raid-dumper", "default-roles-raid"));
        assertThat(realmRoles(HANDLER_CLIENT), containsInAnyOrder("raid-access-handler", "default-roles-raid"));
        assertThat(clientRoleMappingCount(STATIC_CLIENT), is(0));
        assertThat(clientRoleMappingCount(HANDLER_CLIENT), is(0));
        assertThat(groupCount(STATIC_CLIENT), is(0));
        assertThat(groupCount(HANDLER_CLIENT), is(0));

        // Only the two listed clients are reset.
        assertThat(realmRoles(UNLISTED_CLIENT), hasItems("operator", "service-point-user"));
        assertThat(clientRoleMappingCount(UNLISTED_CLIENT), is(1));
        assertThat(groupCount(UNLISTED_CLIENT), is(1));

        // Nothing else about the clients changed.
        assertThat(clientNamed(STATIC_CLIENT).get("enabled").asBoolean(), is(true));
        assertThat(clientSecret(STATIC_CLIENT), is(staticSecret));
        assertThat(clientSecret(HANDLER_CLIENT), is(handlerSecret));

        final var logs = keycloak.logs();
        assertThat(logs, containsString("client '" + STATIC_CLIENT + "' reset to only [raid-dumper]"));
        assertThat(logs, containsString("client '" + HANDLER_CLIENT + "' reset to only [raid-access-handler]"));
        assertThat(logs, not(containsString("client '" + UNLISTED_CLIENT + "'")));
    }

    @Test
    @Order(3)
    void issuedTokensCarryOnlyTheAllowedRealmRole() {
        final var staticClaims = accessToken(STATIC_CLIENT);
        final var staticRoles = texts(staticClaims.path("realm_access").path("roles"));
        assertThat(staticRoles, hasItem("raid-dumper"));
        assertThat(staticRoles, everyItem(not(is(in(REMOVED)))));
        assertThat(staticRoles, not(hasItem("raid-access-handler")));
        assertThat(staticClaims.path("resource_access").has("realm-management"), is(false));

        final var handlerClaims = accessToken(HANDLER_CLIENT);
        final var handlerRoles = texts(handlerClaims.path("realm_access").path("roles"));
        assertThat(handlerRoles, hasItem("raid-access-handler"));
        assertThat(handlerRoles, everyItem(not(is(in(REMOVED)))));
        assertThat(handlerRoles, not(hasItem("raid-dumper")));
        assertThat(handlerClaims.path("resource_access").has("realm-management"), is(false));
    }

    // --- restart again: idempotent ------------------------------------------------------------

    @Test
    @Order(4)
    void secondRestartChangesNothingAndSaysSo() {
        final var staticBefore = realmRoles(STATIC_CLIENT);
        final var handlerBefore = realmRoles(HANDLER_CLIENT);

        restart();

        assertThat(realmRoles(STATIC_CLIENT), containsInAnyOrder(staticBefore.toArray()));
        assertThat(realmRoles(HANDLER_CLIENT), containsInAnyOrder(handlerBefore.toArray()));
        assertThat(clientRoleMappingCount(STATIC_CLIENT), is(0));
        assertThat(groupCount(STATIC_CLIENT), is(0));

        // The steady state is logged at INFO, not silent, and reports no change.
        final var logs = keycloak.logs();
        assertThat(logs, containsString("client '" + STATIC_CLIENT + "' already holds only [raid-dumper]"));
        assertThat(logs, containsString("client '" + HANDLER_CLIENT + "' already holds only [raid-access-handler]"));
        assertThat(logs, not(containsString("reset to only")));
    }

    // --- an operator's choices survive --------------------------------------------------------

    @Test
    @Order(5)
    void disabledClientIsStillResetButStaysDisabled() {
        final var client = (com.fasterxml.jackson.databind.node.ObjectNode) clientNamed(STATIC_CLIENT).deepCopy();
        client.put("enabled", false);
        assertThat(keycloak.adminPut("/raid/clients/" + client.get("id").asText(), client).status(), is(204));
        grantRealmRoles(STATIC_CLIENT, "operator");

        restart();

        assertThat(realmRoles(STATIC_CLIENT), containsInAnyOrder("raid-dumper", "default-roles-raid"));
        assertThat(clientNamed(STATIC_CLIENT).get("enabled").asBoolean(), is(false));
    }

    // --- roles reaching a token through a composite are reported, not changed -----------------

    @Test
    @Order(6)
    void compositeOfAKeptRoleIsWarnedAboutAndLeftAlone() {
        final var operator = keycloak.adminGet("/raid/roles/operator").body();
        assertThat(keycloak.adminPost("/raid/roles/raid-dumper/composites", List.of(operator)).status(), is(204));

        restart();

        final var logs = keycloak.logs();
        assertThat(logs, containsString("client '" + STATIC_CLIENT + "' still receives roles [operator] "
                + "through composites of a kept role"));
        assertThat(logs, not(containsString("client '" + HANDLER_CLIENT + "' still receives")));
        assertThat(names(keycloak.adminGet("/raid/roles/raid-dumper/composites").body()), contains("operator"));
        assertThat(realmRoles(STATIC_CLIENT), containsInAnyOrder("raid-dumper", "default-roles-raid"));
    }
}
