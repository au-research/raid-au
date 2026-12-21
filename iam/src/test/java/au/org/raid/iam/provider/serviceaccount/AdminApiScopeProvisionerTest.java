package au.org.raid.iam.provider.serviceaccount;

import au.org.raid.iam.provider.serviceaccount.AdminApiScopeProvisioner.Outcome;
import au.org.raid.iam.provider.serviceaccount.AdminApiScopeProvisioner.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.models.ClientModel;
import org.keycloak.models.ClientScopeModel;
import org.keycloak.models.RealmModel;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Map;
import java.util.stream.Stream;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/** The admin API scope is added to listed clients only, never created, and a rerun changes nothing. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminApiScopeProvisionerTest {

    private static final String CLIENT_ID = "integration-test-client";
    private static final String SCOPE_NAME = "kc-admin-api";

    @Mock private RealmModel realm;
    @Mock private ClientModel client;
    @Mock private ClientScopeModel adminApiScope;
    @Mock private ClientScopeModel otherScope;

    @BeforeEach
    void setUp() {
        when(adminApiScope.getName()).thenReturn(SCOPE_NAME);
        when(otherScope.getName()).thenReturn("roles");
        when(realm.getClientByClientId(CLIENT_ID)).thenReturn(client);
        when(realm.getClientScopesStream()).thenAnswer(i -> Stream.of(otherScope, adminApiScope));
        when(client.getClientScopes(true)).thenReturn(Map.of("roles", otherScope));
        when(client.getClientScopes(false)).thenReturn(Map.of());
    }

    @Test
    void onlyIntegrationTestClientIsListed() {
        assertThat(AdminApiScopeProvisioner.CLIENT_IDS, contains(CLIENT_ID));
    }

    @Test
    void addsTheScopeAsADefaultScopeWhenTheClientLacksIt() {
        var result = AdminApiScopeProvisioner.provision(realm, CLIENT_ID);

        assertThat(result.outcome(), is(Outcome.ADDED));
        verify(client).addClientScope(adminApiScope, true);
        verify(client, never()).removeClientScope(any());
    }

    @Test
    void leavesAClientThatAlreadyHasTheDefaultScopeUnchanged() {
        when(client.getClientScopes(true)).thenReturn(Map.of("roles", otherScope, SCOPE_NAME, adminApiScope));

        var result = AdminApiScopeProvisioner.provision(realm, CLIENT_ID);

        assertThat(result.outcome(), is(Outcome.UNCHANGED));
        verify(client, never()).addClientScope(any(), anyBoolean());
        verify(client, never()).removeClientScope(any());
    }

    @Test
    void movesAnOptionalScopeToADefaultScope() {
        when(client.getClientScopes(false)).thenReturn(Map.of(SCOPE_NAME, adminApiScope));

        var result = AdminApiScopeProvisioner.provision(realm, CLIENT_ID);

        assertThat(result.outcome(), is(Outcome.MADE_DEFAULT));
        var order = inOrder(client);
        order.verify(client).removeClientScope(adminApiScope);
        order.verify(client).addClientScope(adminApiScope, true);
    }

    @Test
    void absentClientIsLeftAloneAndNothingIsCreated() {
        when(realm.getClientByClientId(CLIENT_ID)).thenReturn(null);

        var result = AdminApiScopeProvisioner.provision(realm, CLIENT_ID);

        assertThat(result.outcome(), is(Outcome.CLIENT_ABSENT));
        verify(realm, never()).addClient(any());
        verify(realm, never()).addClientScope(any());
    }

    @Test
    void realmWithoutTheScopeIsLeftAloneAndTheScopeIsNotCreated() {
        when(realm.getClientScopesStream()).thenAnswer(i -> Stream.of(otherScope));

        var result = AdminApiScopeProvisioner.provision(realm, CLIENT_ID);

        assertThat(result.outcome(), is(Outcome.SCOPE_ABSENT));
        verify(realm, never()).addClientScope(any());
        verify(client, never()).addClientScope(any(), anyBoolean());
    }

    @Test
    void neverChangesAnythingElseAboutTheClient() {
        AdminApiScopeProvisioner.provision(realm, CLIENT_ID);

        verify(client, never()).setEnabled(anyBoolean());
        verify(client, never()).setSecret(any());
        verify(client, never()).setServiceAccountsEnabled(anyBoolean());
        verify(client, never()).setFullScopeAllowed(anyBoolean());
        verify(client, never()).addScopeMapping(any());
    }

    @Test
    void provisioningTheRealmReportsEveryListedClient() {
        var results = AdminApiScopeProvisioner.provision(realm);

        assertThat(results, contains(new Result(CLIENT_ID, Outcome.ADDED)));
    }
}
