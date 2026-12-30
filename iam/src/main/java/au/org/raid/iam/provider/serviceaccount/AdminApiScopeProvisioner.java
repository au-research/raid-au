package au.org.raid.iam.provider.serviceaccount;

import org.keycloak.models.ClientScopeModel;
import org.keycloak.models.Constants;
import org.keycloak.models.RealmModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Gives a fixed set of existing clients Keycloak's admin API client scope ({@value Constants#KEYCLOAK_ADMIN_API_SCOPE})
 * as a default client scope, in one realm.
 *
 * <p>From Keycloak 26.8 the Admin REST API accepts a token only if its {@code scope} includes
 * {@value Constants#KEYCLOAK_ADMIN_API_SCOPE}. The admin roles a client holds are no longer enough. Keycloak's own
 * upgrade adds the scope to {@code admin-cli} and {@code security-admin-console} only, so a service-account client
 * that already called the Admin REST API with its roles gets 401 after the upgrade. The scope grants no permission
 * of its own: what the client may do through the Admin REST API is still decided by its roles.
 *
 * <p>This never creates anything. An absent client is left alone, and so is a realm without the scope (Keycloak
 * creates it). A listed client that has the scope as an optional scope is moved to a default scope, because a
 * service account does not request optional scopes. Nothing else about the client changes.
 *
 * <p>Safe to run on every boot: a second run changes nothing.
 */
public final class AdminApiScopeProvisioner {

    /** Clients that call the Keycloak Admin REST API with their own service-account token. */
    static final Set<String> CLIENT_IDS = Set.of("integration-test-client");

    public enum Outcome {
        /** The realm has no client with this ID. */
        CLIENT_ABSENT,
        /** The realm has no admin API client scope. */
        SCOPE_ABSENT,
        /** The client already has the scope as a default scope. */
        UNCHANGED,
        /** The scope was added to the client as a default scope. */
        ADDED,
        /** The client had the scope as an optional scope; it is now a default scope. */
        MADE_DEFAULT
    }

    /** What happened to one client. */
    public record Result(String clientId, Outcome outcome) {
    }

    private AdminApiScopeProvisioner() {
    }

    /** Provisions every listed client in {@code realm}. One result per listed client, in client ID order. */
    public static List<Result> provision(final RealmModel realm) {
        final var results = new ArrayList<Result>();
        for (final var clientId : new TreeSet<>(CLIENT_IDS)) {
            results.add(provision(realm, clientId));
        }
        return results;
    }

    static Result provision(final RealmModel realm, final String clientId) {
        final var client = realm.getClientByClientId(clientId);
        if (client == null) {
            return new Result(clientId, Outcome.CLIENT_ABSENT);
        }
        final var scope = adminApiScope(realm);
        if (scope == null) {
            return new Result(clientId, Outcome.SCOPE_ABSENT);
        }
        if (client.getClientScopes(true).containsKey(scope.getName())) {
            return new Result(clientId, Outcome.UNCHANGED);
        }
        final var wasOptional = client.getClientScopes(false).containsKey(scope.getName());
        if (wasOptional) {
            client.removeClientScope(scope);
        }
        client.addClientScope(scope, true);
        return new Result(clientId, wasOptional ? Outcome.MADE_DEFAULT : Outcome.ADDED);
    }

    private static ClientScopeModel adminApiScope(final RealmModel realm) {
        return realm.getClientScopesStream()
                .filter(scope -> Constants.KEYCLOAK_ADMIN_API_SCOPE.equals(scope.getName()))
                .findFirst()
                .orElse(null);
    }
}
