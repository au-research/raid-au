package au.org.raid.iam.provider.serviceaccount;

import au.org.raid.iam.provider.serviceaccount.AdminApiScopeProvisioner.Result;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.models.Constants;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Gives the clients in {@link AdminApiScopeProvisioner#CLIENT_IDS} Keycloak's admin API client scope at every
 * Keycloak boot, in every realm. See {@link AdminApiScopeProvisioner} for why and exactly what changes.
 *
 * <p>Same hook as {@link ServiceAccountRoleResetBootstrapper}: Keycloak's {@link PostMigrationEvent}, which fires on
 * first boot and every restart, after any schema migration and realm import and before traffic. So a Keycloak that
 * has just been upgraded never serves a token without the scope. See
 * {@code doc/adr/2026-09-11_boot-time-role-provisioning-via-postmigrationevent.md}. No realm name is configured:
 * every realm is visited.
 *
 * <p>Every outcome is logged at INFO, including "nothing changed". Failures are logged and swallowed per realm:
 * this must never stop Keycloak starting.
 */
@Slf4j
public final class AdminApiScopeBootstrapper {

    private AdminApiScopeBootstrapper() {
    }

    /**
     * Registers the boot-time provisioning. Call from a
     * {@code RealmResourceProviderFactory#postInit(KeycloakSessionFactory)} hook.
     */
    public static void register(final KeycloakSessionFactory factory) {
        factory.register(event -> {
            if (event instanceof PostMigrationEvent) {
                run(factory);
            }
        });
    }

    private static void run(final KeycloakSessionFactory factory) {
        final var realmNames = new LinkedHashMap<String, String>();
        try {
            KeycloakModelUtils.runJobInTransaction(factory, session ->
                    session.realms().getRealmsStream()
                            .forEach(realm -> realmNames.put(realm.getId(), realm.getName())));
        } catch (Exception e) {
            log.error("Admin API scope: could not list realms; skipping. Keycloak startup continues.", e);
            return;
        }

        for (final var realm : realmNames.entrySet()) {
            // Log only after the transaction has committed, so a rolled-back run never reports success.
            final var results = new ArrayList<Result>();
            try {
                KeycloakModelUtils.runJobInTransaction(factory, session -> {
                    results.clear();
                    results.addAll(provisionRealm(session, realm.getKey()));
                });
            } catch (Exception e) {
                log.error("Admin API scope: failed for realm '{}' (id {}); that realm is unchanged and " +
                        "Keycloak startup continues.", realm.getValue(), realm.getKey(), e);
                continue;
            }
            logResults(realm.getValue(), results);
        }
    }

    private static List<Result> provisionRealm(final KeycloakSession session, final String realmId) {
        final var realm = session.realms().getRealm(realmId);
        if (realm == null) {
            return List.of();
        }
        session.getContext().setRealm(realm);
        return AdminApiScopeProvisioner.provision(realm);
    }

    private static void logResults(final String realmName, final List<Result> results) {
        final var scope = Constants.KEYCLOAK_ADMIN_API_SCOPE;
        for (final var result : results) {
            final var client = result.clientId();
            switch (result.outcome()) {
                case CLIENT_ABSENT -> log.info("Admin API scope: realm '{}': client '{}' not present; nothing to do",
                        realmName, client);
                case SCOPE_ABSENT -> log.info("Admin API scope: realm '{}': no '{}' client scope; client '{}' " +
                        "left unchanged", realmName, scope, client);
                case UNCHANGED -> log.info("Admin API scope: realm '{}': client '{}' already has default scope " +
                        "'{}'; nothing changed", realmName, client, scope);
                case ADDED -> log.info("Admin API scope: realm '{}': added default scope '{}' to client '{}'",
                        realmName, scope, client);
                case MADE_DEFAULT -> log.info("Admin API scope: realm '{}': made scope '{}' a default scope " +
                        "of client '{}' (it was optional)", realmName, scope, client);
            }
        }
    }
}
