package au.org.raid.iam.provider.serviceaccount;

import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.RoleModel;
import org.keycloak.models.UserModel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Resets the service accounts of a fixed set of existing clients to exactly the realm roles they
 * are allowed to hold, in one realm.
 *
 * <p>A service account's roles only ever grow in practice: someone grants a role in the admin
 * console to make something work and it is never taken away. These clients are least-privilege by
 * design, so each boot puts them back. For each client in {@link #ALLOWED_ROLES} the service account
 * keeps the realm's default role and the listed realm roles, and loses every other direct realm or
 * client role mapping and every group membership. A missing listed role is granted.
 *
 * <p>This never creates anything: an absent client, or one without service accounts enabled, is
 * left alone, and it never touches a client's secret, enabled flag or other settings. If a listed
 * role does not exist in the realm the client is left unchanged and the problem is reported, so a
 * misconfigured realm is never half reset.
 *
 * <p>Safe to run on every boot: a second run changes nothing.
 */
public final class ServiceAccountRoleResetProvisioner {

    /** Client ID to the only realm roles its service account may hold (besides the realm default role). */
    static final Map<String, Set<String>> ALLOWED_ROLES = allowedRoles();

    public enum Outcome {
        /** The realm has no client with this ID. */
        CLIENT_ABSENT,
        /** The client exists but service accounts are not enabled. */
        SERVICE_ACCOUNTS_DISABLED,
        /** The client has service accounts enabled but no service account user exists. */
        SERVICE_ACCOUNT_MISSING,
        /** An allowed role does not exist in the realm; the client was not touched. */
        ROLE_MISSING,
        UNCHANGED,
        UPDATED
    }

    /** What happened to one client. The change lists are empty unless the outcome is {@link Outcome#UPDATED}.
     * {@code extraEffectiveRoles} is reported for {@link Outcome#UNCHANGED} and {@link Outcome#UPDATED}: roles the
     * service account still receives through composites of a kept role, beyond the allowed roles and the realm
     * default role's own contents. It is report only; no composite is changed. */
    public record Result(String clientId, Outcome outcome, List<String> missingRoles,
                         List<String> removedRoles, List<String> grantedRoles, List<String> leftGroups,
                         List<String> extraEffectiveRoles) {

        static Result of(final String clientId, final Outcome outcome) {
            return new Result(clientId, outcome, List.of(), List.of(), List.of(), List.of(), List.of());
        }
    }

    private ServiceAccountRoleResetProvisioner() {
    }

    private static Map<String, Set<String>> allowedRoles() {
        return Map.of(
                "static-page-client", Set.of("raid-dumper"),
                "raid-access-handler", Set.of("raid-access-handler"));
    }

    /** Resets every listed client in {@code realm}. One result per listed client, in client ID order. */
    public static List<Result> reset(final KeycloakSession session, final RealmModel realm) {
        final var results = new ArrayList<Result>();
        for (final var entry : new TreeMap<>(ALLOWED_ROLES).entrySet()) {
            results.add(reset(session, realm, entry.getKey(), entry.getValue()));
        }
        return results;
    }

    static Result reset(final KeycloakSession session, final RealmModel realm, final String clientId,
                        final Set<String> allowedRoleNames) {
        final var client = realm.getClientByClientId(clientId);
        if (client == null) {
            return Result.of(clientId, Outcome.CLIENT_ABSENT);
        }
        if (!client.isServiceAccountsEnabled()) {
            return Result.of(clientId, Outcome.SERVICE_ACCOUNTS_DISABLED);
        }

        // Resolve every allowed role first, so a client is reset completely or not at all.
        final var allowed = new ArrayList<RoleModel>();
        final var missing = new ArrayList<String>();
        for (final var name : new TreeSet<>(allowedRoleNames)) {
            final var role = realm.getRole(name);
            if (role == null) {
                missing.add(name);
            } else {
                allowed.add(role);
            }
        }
        if (!missing.isEmpty()) {
            return new Result(clientId, Outcome.ROLE_MISSING, missing, List.of(), List.of(), List.of(), List.of());
        }

        final var serviceAccount = session.users().getServiceAccount(client);
        if (serviceAccount == null) {
            return Result.of(clientId, Outcome.SERVICE_ACCOUNT_MISSING);
        }
        return reconcile(realm, serviceAccount, allowed, clientId);
    }

    private static Result reconcile(final RealmModel realm, final UserModel serviceAccount,
                                    final List<RoleModel> allowed, final String clientId) {
        final var removedRoles = new ArrayList<String>();
        final var grantedRoles = new ArrayList<String>();
        final var leftGroups = new ArrayList<String>();

        // Group memberships carry roles too. Materialise before mutating.
        for (final var group : serviceAccount.getGroupsStream().toList()) {
            serviceAccount.leaveGroup(group);
            leftGroups.add(group.getName());
        }

        // getRoleMappingsStream() is direct mappings only, realm and client roles alike.
        final var defaultRole = realm.getDefaultRole();
        for (final var role : serviceAccount.getRoleMappingsStream().toList()) {
            final var isDefaultRole = defaultRole != null && role.getId().equals(defaultRole.getId());
            final var isAllowed = allowed.stream().anyMatch(a -> a.getId().equals(role.getId()));
            if (!isDefaultRole && !isAllowed) {
                serviceAccount.deleteRoleMapping(role);
                removedRoles.add(describe(role));
            }
        }

        for (final var role : allowed) {
            if (!serviceAccount.hasDirectRole(role)) {
                serviceAccount.grantRole(role);
                grantedRoles.add(role.getName());
            }
        }

        final var changed = !removedRoles.isEmpty() || !grantedRoles.isEmpty() || !leftGroups.isEmpty();
        return new Result(clientId, changed ? Outcome.UPDATED : Outcome.UNCHANGED, List.of(),
                removedRoles, grantedRoles, leftGroups, extraEffectiveRoles(realm, allowed));
    }

    /**
     * Roles reaching the service account through composites, beyond what the reset allows. After the
     * reset the direct mappings are the allowed roles and the default role, so the effective roles
     * are those two sets expanded through their composites. Anything the allowed roles bring in that
     * is neither allowed nor part of the default role's expansion is extra. The default role's own
     * contents are the operator's responsibility and are not reported.
     */
    private static List<String> extraEffectiveRoles(final RealmModel realm, final List<RoleModel> allowed) {
        final var permitted = new HashSet<String>();
        allowed.forEach(role -> permitted.add(role.getId()));
        final var defaultRole = realm.getDefaultRole();
        if (defaultRole != null) {
            permitted.add(defaultRole.getId());
            expand(defaultRole).forEach(role -> permitted.add(role.getId()));
        }
        final var extra = new TreeMap<String, RoleModel>();
        for (final var role : allowed) {
            for (final var inherited : expand(role)) {
                if (!permitted.contains(inherited.getId())) {
                    extra.put(describe(inherited), inherited);
                }
            }
        }
        return List.copyOf(extra.keySet());
    }

    /** Every role reachable through composites below {@code role}, excluding {@code role} itself. */
    private static List<RoleModel> expand(final RoleModel role) {
        final var seen = new HashSet<String>();
        seen.add(role.getId());
        final var found = new ArrayList<RoleModel>();
        final var queue = new ArrayDeque<RoleModel>();
        queue.add(role);
        while (!queue.isEmpty()) {
            final var current = queue.poll();
            if (!current.isComposite()) {
                continue;
            }
            for (final var child : current.getCompositesStream().toList()) {
                if (seen.add(child.getId())) {
                    found.add(child);
                    queue.add(child);
                }
            }
        }
        return found;
    }

    /** Realm roles by name, client roles as {@code clientId/name}. */
    private static String describe(final RoleModel role) {
        if (role.isClientRole() && role.getContainer() instanceof ClientModel owner) {
            return owner.getClientId() + "/" + role.getName();
        }
        return role.getName();
    }
}
