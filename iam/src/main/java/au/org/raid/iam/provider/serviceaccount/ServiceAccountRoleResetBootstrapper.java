package au.org.raid.iam.provider.serviceaccount;

import lombok.extern.slf4j.Slf4j;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;

import java.util.ArrayList;
import java.util.TreeSet;

import static au.org.raid.iam.provider.serviceaccount.ServiceAccountRoleResetProvisioner.ALLOWED_ROLES;

/**
 * Resets the service accounts of {@code static-page-client} and {@code raid-access-handler} to
 * their allowed realm roles at every Keycloak boot, in every realm. See
 * {@link ServiceAccountRoleResetProvisioner} for exactly what is reset.
 *
 * <p>Same hook as the federation harvest client ({@code FederationHarvestClientBootstrapper}):
 * Keycloak's {@link PostMigrationEvent}, which fires on first boot and every restart, after realm
 * import and before traffic. See
 * {@code doc/adr/2026-09-11_boot-time-role-provisioning-via-postmigrationevent.md}. The client
 * list is a constant in code, and no realm name is configured: every realm is visited.
 *
 * <p>Every outcome is logged at INFO, including "nothing changed", so an operator can confirm from
 * the boot log that the reset ran and what it did. Failures are logged and swallowed per realm:
 * this must never stop Keycloak starting.
 */
@Slf4j
public final class ServiceAccountRoleResetBootstrapper {

    private ServiceAccountRoleResetBootstrapper() {
    }

    /**
     * Registers the boot-time reset. Call from a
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
        final var realmIds = new ArrayList<String>();
        try {
            KeycloakModelUtils.runJobInTransaction(factory, session ->
                    session.realms().getRealmsStream().forEach(realm -> realmIds.add(realm.getId())));
        } catch (Exception e) {
            log.error("Service account reset: could not list realms; skipping. Keycloak startup continues.", e);
            return;
        }

        for (final var realmId : realmIds) {
            try {
                KeycloakModelUtils.runJobInTransaction(factory, session -> resetRealm(session, realmId));
            } catch (Exception e) {
                log.error("Service account reset: failed for realm id {}; that realm is unchanged and " +
                        "Keycloak startup continues.", realmId, e);
            }
        }
    }

    private static void resetRealm(final KeycloakSession session, final String realmId) {
        final var realm = session.realms().getRealm(realmId);
        if (realm == null) {
            return;
        }
        session.getContext().setRealm(realm);

        for (final var result : ServiceAccountRoleResetProvisioner.reset(session, realm)) {
            final var client = result.clientId();
            final var allowed = String.join(", ", new TreeSet<>(ALLOWED_ROLES.get(client)));
            switch (result.outcome()) {
                case CLIENT_ABSENT -> log.info("Service account reset: realm '{}': client '{}' not present; " +
                        "nothing to do", realm.getName(), client);
                case SERVICE_ACCOUNTS_DISABLED -> log.info("Service account reset: realm '{}': client '{}' " +
                        "has service accounts disabled; nothing to do", realm.getName(), client);
                case SERVICE_ACCOUNT_MISSING -> log.error("Service account reset: realm '{}': client '{}' has " +
                        "service accounts enabled but no service account user; left unchanged",
                        realm.getName(), client);
                case ROLE_MISSING -> log.error("Service account reset: realm '{}': client '{}' left unchanged " +
                        "because required realm role(s) {} do not exist; the roles are never created here",
                        realm.getName(), client, result.missingRoles());
                case UNCHANGED -> log.info("Service account reset: realm '{}': client '{}' already holds only " +
                        "[{}] plus the realm default role; nothing changed", realm.getName(), client, allowed);
                case UPDATED -> log.info("Service account reset: realm '{}': client '{}' reset to only [{}] " +
                        "plus the realm default role: removed roles {}, granted roles {}, left groups {}",
                        realm.getName(), client, allowed, result.removedRoles(), result.grantedRoles(),
                        result.leftGroups());
            }
        }
    }
}
