package au.org.raid.iam.provider.credential;

import au.org.raid.iam.provider.federation.FederationHarvestClientBootstrapper;
import au.org.raid.iam.provider.orcidupdater.OrcidUpdaterClientBootstrapper;
import au.org.raid.iam.provider.serviceaccount.AdminApiScopeBootstrapper;
import au.org.raid.iam.provider.serviceaccount.ServiceAccountRoleResetBootstrapper;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.services.resource.RealmResourceProvider;
import org.keycloak.services.resource.RealmResourceProviderFactory;

public class ClientCredentialControllerResourceProviderFactory implements RealmResourceProviderFactory {
    public static final String ID = "client-credential";

    @Override
    public RealmResourceProvider create(final KeycloakSession session) {
        return new ClientCredentialControllerResourceProvider(session);
    }

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public void init(final Config.Scope config) {

    }

    @Override
    public void postInit(final KeycloakSessionFactory factory) {
        // Create the federation harvest client at every boot.
        FederationHarvestClientBootstrapper.register(factory);
        OrcidUpdaterClientBootstrapper.register(factory);
        // Put the static site and access handler service accounts back to their allowed roles at every boot.
        ServiceAccountRoleResetBootstrapper.register(factory);
        // Give clients that call the Keycloak Admin REST API the scope Keycloak 26.8 requires, at every boot.
        AdminApiScopeBootstrapper.register(factory);
    }

    @Override
    public void close() {

    }
}
