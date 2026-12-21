package au.org.raid.iam.provider.serviceaccount;

import au.org.raid.iam.provider.serviceaccount.AdminApiScopeProvisioner.Outcome;
import au.org.raid.iam.provider.serviceaccount.AdminApiScopeProvisioner.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.keycloak.models.*;
import org.keycloak.models.utils.KeycloakModelUtils;
import org.keycloak.models.utils.PostMigrationEvent;
import org.keycloak.provider.ProviderEvent;
import org.keycloak.provider.ProviderEventListener;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** The admin API scope is provisioned unattended at boot in every realm, and never stops Keycloak starting. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminApiScopeBootstrapperTest {

    @Mock private KeycloakSessionFactory sessionFactory;
    @Mock private KeycloakSession session;
    @Mock private KeycloakContext context;
    @Mock private RealmProvider realmProvider;

    private ProviderEventListener listener;

    @BeforeEach
    void register() {
        when(session.realms()).thenReturn(realmProvider);
        when(session.getContext()).thenReturn(context);
        AdminApiScopeBootstrapper.register(sessionFactory);
        var captor = ArgumentCaptor.forClass(ProviderEventListener.class);
        verify(sessionFactory).register(captor.capture());
        listener = captor.getValue();
    }

    private static void runTasksInline(final MockedStatic<KeycloakModelUtils> mocked, final KeycloakSession session) {
        mocked.when(() -> KeycloakModelUtils.runJobInTransaction(any(), any()))
                .thenAnswer(invocation -> {
                    KeycloakSessionTask task = invocation.getArgument(1);
                    task.run(session);
                    return null;
                });
    }

    private RealmModel realm(final String id, final String name) {
        var realm = mock(RealmModel.class);
        when(realm.getId()).thenReturn(id);
        when(realm.getName()).thenReturn(name);
        when(realmProvider.getRealm(id)).thenReturn(realm);
        return realm;
    }

    private void realmsAre(final RealmModel... realms) {
        when(realmProvider.getRealmsStream()).thenAnswer(i -> Stream.of(realms));
    }

    private static List<Result> results(final Outcome outcome) {
        return List.of(new Result("integration-test-client", outcome));
    }

    @Test
    void provisionsEveryRealmWithoutAnyConfiguredRealmName() {
        var master = realm("m", "master");
        var raid = realm("r", "raid");
        realmsAre(master, raid);

        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(AdminApiScopeProvisioner.class)) {
            runTasksInline(utils, session);
            provisioner.when(() -> AdminApiScopeProvisioner.provision(any(RealmModel.class)))
                    .thenReturn(results(Outcome.UNCHANGED));

            listener.onEvent(new PostMigrationEvent(sessionFactory));

            provisioner.verify(() -> AdminApiScopeProvisioner.provision(master));
            provisioner.verify(() -> AdminApiScopeProvisioner.provision(raid));
        }
        verify(context).setRealm(master);
        verify(context).setRealm(raid);
    }

    @Test
    void everyOutcomeIsHandledWithoutThrowing() {
        var raid = realm("r", "raid");
        realmsAre(raid);

        for (var outcome : Outcome.values()) {
            try (var utils = mockStatic(KeycloakModelUtils.class);
                 var provisioner = mockStatic(AdminApiScopeProvisioner.class)) {
                runTasksInline(utils, session);
                provisioner.when(() -> AdminApiScopeProvisioner.provision(any(RealmModel.class)))
                        .thenReturn(results(outcome));

                assertDoesNotThrow(() -> listener.onEvent(new PostMigrationEvent(sessionFactory)));
            }
        }
    }

    @Test
    void oneFailingRealmDoesNotStopTheOthersOrBoot() {
        var broken = realm("b", "broken");
        var raid = realm("r", "raid");
        realmsAre(broken, raid);

        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(AdminApiScopeProvisioner.class)) {
            runTasksInline(utils, session);
            provisioner.when(() -> AdminApiScopeProvisioner.provision(eq(broken)))
                    .thenThrow(new RuntimeException("boom"));
            provisioner.when(() -> AdminApiScopeProvisioner.provision(eq(raid)))
                    .thenReturn(results(Outcome.ADDED));

            assertDoesNotThrow(() -> listener.onEvent(new PostMigrationEvent(sessionFactory)));

            provisioner.verify(() -> AdminApiScopeProvisioner.provision(raid));
        }
    }

    @Test
    void failureListingRealmsDoesNotStopBoot() {
        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(AdminApiScopeProvisioner.class)) {
            utils.when(() -> KeycloakModelUtils.runJobInTransaction(any(), any()))
                    .thenThrow(new RuntimeException("db down"));

            assertDoesNotThrow(() -> listener.onEvent(new PostMigrationEvent(sessionFactory)));
            provisioner.verifyNoInteractions();
        }
    }

    @Test
    void realmDeletedBetweenListingAndProvisioningIsSkipped() {
        var gone = realm("g", "gone");
        realmsAre(gone);
        when(realmProvider.getRealm("g")).thenReturn(null);

        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(AdminApiScopeProvisioner.class)) {
            runTasksInline(utils, session);

            assertDoesNotThrow(() -> listener.onEvent(new PostMigrationEvent(sessionFactory)));
            provisioner.verifyNoInteractions();
        }
    }

    @Test
    void otherEventsAreIgnored() {
        try (var utils = mockStatic(KeycloakModelUtils.class)) {
            listener.onEvent(mock(ProviderEvent.class));
            utils.verifyNoInteractions();
        }
    }
}
