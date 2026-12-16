package au.org.raid.iam.provider.serviceaccount;

import au.org.raid.iam.provider.serviceaccount.ServiceAccountRoleResetProvisioner.Outcome;
import au.org.raid.iam.provider.serviceaccount.ServiceAccountRoleResetProvisioner.Result;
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

/** The reset runs unattended at boot in every realm, and never stops Keycloak starting. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServiceAccountRoleResetBootstrapperTest {

    @Mock private KeycloakSessionFactory sessionFactory;
    @Mock private KeycloakSession session;
    @Mock private KeycloakContext context;
    @Mock private RealmProvider realmProvider;

    private ProviderEventListener listener;

    @BeforeEach
    void register() {
        when(session.realms()).thenReturn(realmProvider);
        when(session.getContext()).thenReturn(context);
        ServiceAccountRoleResetBootstrapper.register(sessionFactory);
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
        return List.of(Result.of("raid-access-handler", outcome), Result.of("static-page-client", outcome));
    }

    @Test
    void resetsEveryRealmWithoutAnyConfiguredRealmName() {
        var master = realm("m", "master");
        var raid = realm("r", "raid");
        realmsAre(master, raid);

        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(ServiceAccountRoleResetProvisioner.class)) {
            runTasksInline(utils, session);
            provisioner.when(() -> ServiceAccountRoleResetProvisioner.reset(any(), any()))
                    .thenReturn(results(Outcome.UNCHANGED));

            listener.onEvent(new PostMigrationEvent(sessionFactory));

            provisioner.verify(() -> ServiceAccountRoleResetProvisioner.reset(session, master));
            provisioner.verify(() -> ServiceAccountRoleResetProvisioner.reset(session, raid));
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
                 var provisioner = mockStatic(ServiceAccountRoleResetProvisioner.class)) {
                runTasksInline(utils, session);
                provisioner.when(() -> ServiceAccountRoleResetProvisioner.reset(any(), any()))
                        .thenReturn(List.of(
                                new Result("raid-access-handler", outcome, List.of("raid-access-handler"),
                                        List.of("operator"), List.of("raid-access-handler"), List.of("g"),
                                        List.of("operator")),
                                new Result("static-page-client", outcome, List.of("raid-dumper"),
                                        List.of(), List.of(), List.of(), List.of())));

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
             var provisioner = mockStatic(ServiceAccountRoleResetProvisioner.class)) {
            runTasksInline(utils, session);
            provisioner.when(() -> ServiceAccountRoleResetProvisioner.reset(any(), eq(broken)))
                    .thenThrow(new RuntimeException("boom"));
            provisioner.when(() -> ServiceAccountRoleResetProvisioner.reset(any(), eq(raid)))
                    .thenReturn(results(Outcome.UPDATED));

            assertDoesNotThrow(() -> listener.onEvent(new PostMigrationEvent(sessionFactory)));

            provisioner.verify(() -> ServiceAccountRoleResetProvisioner.reset(session, raid));
        }
    }

    @Test
    void failureListingRealmsDoesNotStopBoot() {
        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(ServiceAccountRoleResetProvisioner.class)) {
            utils.when(() -> KeycloakModelUtils.runJobInTransaction(any(), any()))
                    .thenThrow(new RuntimeException("db down"));

            assertDoesNotThrow(() -> listener.onEvent(new PostMigrationEvent(sessionFactory)));
            provisioner.verifyNoInteractions();
        }
    }

    @Test
    void realmDeletedBetweenListingAndResettingIsSkipped() {
        var gone = realm("g", "gone");
        realmsAre(gone);
        when(realmProvider.getRealm("g")).thenReturn(null);

        try (var utils = mockStatic(KeycloakModelUtils.class);
             var provisioner = mockStatic(ServiceAccountRoleResetProvisioner.class)) {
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
