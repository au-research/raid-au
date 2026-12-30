package au.org.raid.iam.provider.serviceaccount;

import au.org.raid.iam.provider.serviceaccount.ServiceAccountRoleResetProvisioner.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.models.*;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Each listed client's service account is put back to exactly its allowed realm roles. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServiceAccountRoleResetProvisionerTest {

    @Mock private KeycloakSession session;
    @Mock private RealmModel realm;
    @Mock private UserProvider userProvider;
    @Mock private RoleModel raidDumper;
    @Mock private RoleModel accessHandlerRole;
    @Mock private RoleModel defaultRole;
    @Mock private ClientModel staticClient;
    @Mock private ClientModel handlerClient;
    @Mock private UserModel staticAccount;
    @Mock private UserModel handlerAccount;

    @BeforeEach
    void setUp() {
        when(session.users()).thenReturn(userProvider);
        when(realm.getName()).thenReturn("raid");
        when(realm.getDefaultRole()).thenReturn(defaultRole);
        role(raidDumper, "raid-dumper");
        role(accessHandlerRole, "raid-access-handler");
        role(defaultRole, "default-roles-raid");
        when(realm.getRole("raid-dumper")).thenReturn(raidDumper);
        when(realm.getRole("raid-access-handler")).thenReturn(accessHandlerRole);

        client(staticClient, "static-page-client", staticAccount);
        client(handlerClient, "raid-access-handler", handlerAccount);
        holds(staticAccount, raidDumper, defaultRole);
        holds(handlerAccount, accessHandlerRole, defaultRole);
    }

    private static void role(final RoleModel role, final String name) {
        when(role.getId()).thenReturn(name + "-id");
        when(role.getName()).thenReturn(name);
    }

    private RoleModel realmRole(final String name) {
        var role = mock(RoleModel.class);
        role(role, name);
        return role;
    }

    private RoleModel clientRole(final String clientId, final String name) {
        var owner = mock(ClientModel.class);
        when(owner.getClientId()).thenReturn(clientId);
        var role = realmRole(name);
        when(role.isClientRole()).thenReturn(true);
        when(role.getContainer()).thenReturn(owner);
        return role;
    }

    private void client(final ClientModel client, final String clientId, final UserModel account) {
        when(realm.getClientByClientId(clientId)).thenReturn(client);
        when(client.isServiceAccountsEnabled()).thenReturn(true);
        when(userProvider.getServiceAccount(client)).thenReturn(account);
    }

    /** Stateful role mappings, so a second run sees what the first one did. */
    private static void holds(final UserModel account, final RoleModel... roles) {
        var mappings = new java.util.ArrayList<>(List.of(roles));
        when(account.getRoleMappingsStream()).thenAnswer(i -> mappings.stream());
        when(account.hasDirectRole(any())).thenAnswer(i -> mappings.contains(i.<RoleModel>getArgument(0)));
        doAnswer(i -> mappings.remove(i.<RoleModel>getArgument(0))).when(account).deleteRoleMapping(any());
        doAnswer(i -> mappings.add(i.<RoleModel>getArgument(0))).when(account).grantRole(any());
        when(account.getGroupsStream()).thenAnswer(i -> Stream.empty());
    }

    private Map<String, ServiceAccountRoleResetProvisioner.Result> reset() {
        var byClient = new java.util.HashMap<String, ServiceAccountRoleResetProvisioner.Result>();
        ServiceAccountRoleResetProvisioner.reset(session, realm).forEach(r -> byClient.put(r.clientId(), r));
        return byClient;
    }

    @Test
    void listsExactlyTheTwoClientsWithTheirAllowedRoles() {
        assertThat(ServiceAccountRoleResetProvisioner.ALLOWED_ROLES, is(Map.of(
                "static-page-client", Set.of("raid-dumper"),
                "raid-access-handler", Set.of("raid-access-handler"))));
    }

    @Test
    void removesExtraRealmAndClientRolesAndKeepsTheAllowedAndDefaultRoles() {
        var operator = realmRole("operator");
        var servicePointUser = realmRole("service-point-user");
        var clientRole = clientRole("realm-management", "manage-users");
        holds(staticAccount, raidDumper, defaultRole, operator, servicePointUser, clientRole);
        holds(handlerAccount, accessHandlerRole, defaultRole, operator);

        var results = reset();

        var staticResult = results.get("static-page-client");
        assertThat(staticResult.outcome(), is(Outcome.UPDATED));
        assertThat(staticResult.removedRoles(),
                containsInAnyOrder("operator", "service-point-user", "realm-management/manage-users"));
        verify(staticAccount).deleteRoleMapping(operator);
        verify(staticAccount).deleteRoleMapping(servicePointUser);
        verify(staticAccount).deleteRoleMapping(clientRole);
        verify(staticAccount, never()).deleteRoleMapping(raidDumper);
        verify(staticAccount, never()).deleteRoleMapping(defaultRole);
        verify(staticAccount, never()).grantRole(any());
        verify(handlerAccount).deleteRoleMapping(operator);
        assertThat(results.get("raid-access-handler").outcome(), is(Outcome.UPDATED));
    }

    @Test
    void doesNotGiveEachClientTheOtherClientsRole() {
        // static-page-client may hold only raid-dumper; raid-access-handler only raid-access-handler.
        holds(staticAccount, defaultRole, accessHandlerRole);

        var results = reset();

        verify(staticAccount).deleteRoleMapping(accessHandlerRole);
        verify(staticAccount).grantRole(raidDumper);
        assertThat(results.get("static-page-client").removedRoles(), org.hamcrest.Matchers.contains("raid-access-handler"));
        assertThat(results.get("static-page-client").grantedRoles(), org.hamcrest.Matchers.contains("raid-dumper"));
    }

    @Test
    void leavesEveryGroup() {
        var group = mock(GroupModel.class);
        when(group.getName()).thenReturn("service-point-7");
        when(staticAccount.getGroupsStream()).thenAnswer(i -> Stream.of(group));

        var results = reset();

        verify(staticAccount).leaveGroup(group);
        assertThat(results.get("static-page-client").outcome(), is(Outcome.UPDATED));
        assertThat(results.get("static-page-client").leftGroups(), org.hamcrest.Matchers.contains("service-point-7"));
        verify(handlerAccount, never()).leaveGroup(any());
    }

    @Test
    void grantsAMissingAllowedRole() {
        holds(handlerAccount, defaultRole);

        var results = reset();

        verify(handlerAccount).grantRole(accessHandlerRole);
        assertThat(results.get("raid-access-handler").outcome(), is(Outcome.UPDATED));
        assertThat(results.get("raid-access-handler").grantedRoles(), org.hamcrest.Matchers.contains("raid-access-handler"));
        assertThat(results.get("raid-access-handler").removedRoles(), is(empty()));
    }

    @Test
    void alreadyCorrectReportsNoChangeAndTouchesNothing() {
        var results = reset();

        assertThat(results.get("static-page-client").outcome(), is(Outcome.UNCHANGED));
        assertThat(results.get("raid-access-handler").outcome(), is(Outcome.UNCHANGED));
        verify(staticAccount, never()).deleteRoleMapping(any());
        verify(staticAccount, never()).grantRole(any());
        verify(staticAccount, never()).leaveGroup(any());
        verify(handlerAccount, never()).deleteRoleMapping(any());
        verify(handlerAccount, never()).grantRole(any());
    }

    @Test
    void secondRunAfterAResetChangesNothing() {
        holds(staticAccount, raidDumper, defaultRole, realmRole("operator"));

        assertThat(reset().get("static-page-client").outcome(), is(Outcome.UPDATED));
        assertThat(reset().get("static-page-client").outcome(), is(Outcome.UNCHANGED));
    }

    @Test
    void absentClientIsANoOpAndNothingIsCreated() {
        when(realm.getClientByClientId("static-page-client")).thenReturn(null);

        var results = reset();

        assertThat(results.get("static-page-client").outcome(), is(Outcome.CLIENT_ABSENT));
        assertThat(results.get("raid-access-handler").outcome(), is(Outcome.UNCHANGED));
        verifyNoInteractions(staticAccount);
        verify(session, never()).clients();
        verify(realm, never()).addRole(anyString());
        verify(realm, never()).addRole(anyString(), anyString());
    }

    @Test
    void realmWithNeitherClientIsLeftAlone() {
        // master, for example.
        when(realm.getClientByClientId(anyString())).thenReturn(null);

        var results = reset();

        assertThat(results.values().stream().map(r -> r.outcome()).toList(),
                everyItem(is(Outcome.CLIENT_ABSENT)));
        verify(userProvider, never()).getServiceAccount(any());
    }

    @Test
    void serviceAccountsDisabledIsANoOpAndIsNeverEnabled() {
        when(staticClient.isServiceAccountsEnabled()).thenReturn(false);
        holds(staticAccount, raidDumper, defaultRole, realmRole("operator"));

        var results = reset();

        assertThat(results.get("static-page-client").outcome(), is(Outcome.SERVICE_ACCOUNTS_DISABLED));
        verify(userProvider, never()).getServiceAccount(staticClient);
        verify(staticAccount, never()).deleteRoleMapping(any());
        verify(staticClient, never()).setServiceAccountsEnabled(true);
        verify(staticClient, never()).setEnabled(anyBoolean());
        verify(staticClient, never()).setSecret(anyString());
    }

    @Test
    void allowedRoleMissingFromTheRealmLeavesTheClientUnchangedAndCreatesNoRole() {
        when(realm.getRole("raid-dumper")).thenReturn(null);
        holds(staticAccount, defaultRole, realmRole("operator"));

        var results = reset();

        var result = results.get("static-page-client");
        assertThat(result.outcome(), is(Outcome.ROLE_MISSING));
        assertThat(result.missingRoles(), org.hamcrest.Matchers.contains("raid-dumper"));
        verify(staticAccount, never()).deleteRoleMapping(any());
        verify(staticAccount, never()).grantRole(any());
        verify(staticAccount, never()).leaveGroup(any());
        verify(realm, never()).addRole(anyString());
        verify(realm, never()).addRole(anyString(), anyString());
        // The other client is unaffected.
        assertThat(results.get("raid-access-handler").outcome(), is(Outcome.UNCHANGED));
    }

    @Test
    void missingServiceAccountUserIsReportedNotCreated() {
        when(userProvider.getServiceAccount(staticClient)).thenReturn(null);

        var results = reset();

        assertThat(results.get("static-page-client").outcome(), is(Outcome.SERVICE_ACCOUNT_MISSING));
        verify(userProvider, never()).addUser(any(), anyString());
    }

    @Test
    void realmWithoutADefaultRoleStillResets() {
        when(realm.getDefaultRole()).thenReturn(null);
        holds(staticAccount, raidDumper, realmRole("operator"));

        assertThat(reset().get("static-page-client").outcome(), is(Outcome.UPDATED));
        verify(staticAccount).deleteRoleMapping(argThat(r -> "operator".equals(r.getName())));
    }

    private static void composite(final RoleModel parent, final RoleModel... children) {
        when(parent.isComposite()).thenReturn(true);
        when(parent.getCompositesStream()).thenAnswer(i -> Stream.of(children));
    }

    @Test
    void cleanRolesReportNoExtraEffectiveRoles() {
        var results = reset();

        assertThat(results.get("static-page-client").extraEffectiveRoles(), is(empty()));
        assertThat(results.get("raid-access-handler").extraEffectiveRoles(), is(empty()));
    }

    @Test
    void allowedRoleThatIsACompositeOfOperatorIsReportedButNotChanged() {
        var operator = realmRole("operator");
        composite(raidDumper, operator);

        var results = reset();

        var result = results.get("static-page-client");
        assertThat(result.outcome(), is(Outcome.UNCHANGED));
        assertThat(result.extraEffectiveRoles(), org.hamcrest.Matchers.contains("operator"));
        assertThat(results.get("raid-access-handler").extraEffectiveRoles(), is(empty()));
        verify(raidDumper, never()).addCompositeRole(any());
        verify(raidDumper, never()).removeCompositeRole(any());
        verify(staticAccount, never()).deleteRoleMapping(any());
    }

    @Test
    void nestedCompositesAreExpandedAndClientRolesAreNamedByClient() {
        var manage = clientRole("realm-management", "manage-users");
        var middle = realmRole("middle");
        composite(middle, manage);
        composite(raidDumper, middle);

        var result = reset().get("static-page-client");

        assertThat(result.extraEffectiveRoles(), containsInAnyOrder("middle", "realm-management/manage-users"));
    }

    @Test
    void rolesInsideTheDefaultRoleAreNotReported() {
        var offline = realmRole("offline_access");
        composite(defaultRole, offline);
        composite(raidDumper, offline);

        assertThat(reset().get("static-page-client").extraEffectiveRoles(), is(empty()));
    }

    @Test
    void compositeCyclesTerminate() {
        var other = realmRole("other");
        composite(raidDumper, other);
        composite(other, raidDumper);

        assertThat(reset().get("static-page-client").extraEffectiveRoles(), org.hamcrest.Matchers.contains("other"));
    }
}
