# Keycloak Configuration

This document describes the configuration of the `raid` Keycloak realm used by the RAiD Registration Agency. It covers clients, client scopes, roles, groups, users, and token settings as configured in the local development environment.

> The production realm has drifted from local dev and holds clients that appear in
> no realm import file. See [keycloak-production-clients.md](keycloak-production-clients.md)
> for the clients that exist at `iam.prod.raid.org.au` and what uses them.

The local Keycloak instance runs **Keycloak 26.5.5** on **Java 21**.

## Admin Console

The admin console is available at [http://localhost:8001/admin/master/console/](http://localhost:8001/admin/master/console/) with credentials `admin` / `admin`. After logging in, switch to the **raid** realm via **Manage realms** in the sidebar.

![Realm settings](images/admin-console/realm-settings.png)

## Realm Settings

| Setting                    | Value              |
|----------------------------|--------------------|
| Realm name                 | `raid`             |
| Enabled                    | Yes                |
| Registration allowed       | No                 |
| Login with email           | Yes                |
| Duplicate emails allowed   | No                 |
| Reset password             | No                 |
| Brute force protection     | No                 |
| SSL required               | External requests  |
| User-managed access        | Off                |

### Token Lifespans

| Token                       | Lifespan    |
|-----------------------------|-------------|
| Access token                | 24 hours    |
| SSO session idle            | 24 hours    |
| SSO session max             | 2 hours     |
| Offline session idle        | 30 days     |
| Access code                 | 60 seconds  |
| Action token (admin)        | 12 hours    |
| Action token (user)         | 5 minutes   |

![Token settings](images/admin-console/realm-token-settings.png)

### Login Settings

![Login settings](images/admin-console/realm-login-settings.png)

### Themes

Two custom login themes are available (defined in `iam/themes/`):

- **ardc-branding** — ARDC-branded login page with combined logos
- **raid-custom** — RAiD-branded login page

No custom theme is set at the realm level in local dev (uses Keycloak default). Deployed environments use the custom themes.

## Clients

![Clients list](images/admin-console/clients-list.png)

### raid-api (Public Client)

The primary client used by the **raid-agency-app** React frontend. Uses the Authorization Code flow with PKCE.

![raid-api client settings](images/admin-console/raid-api-client.png)

| Setting                      | Value                      |
|------------------------------|----------------------------|
| Client type                  | OpenID Connect             |
| Public client                | Yes                        |
| Standard flow                | Yes                        |
| Direct access grants         | Yes                        |
| Service accounts             | No                         |
| Valid redirect URIs           | `http://localhost:7080/*`  |
| Web origins                  | `http://localhost:7080`    |

**Default client scopes**: `web-origins`, `acr`, `roles`, `user_raids`, `basic`, `admin_raids`, `service_point_group_id`

This client includes all the custom scopes needed for the application — `service_point_group_id`, `user_raids`, and `admin_raids` — which inject user attributes into the access token.

### raid-api-2 (Confidential Client)

A confidential client for server-side authorization code flow integrations.

| Setting                      | Value        |
|------------------------------|--------------|
| Public client                | No           |
| Standard flow                | Yes          |
| Direct access grants         | Yes          |
| Service accounts             | No           |
| Valid redirect URIs           | `/*`         |
| Default client scopes        | `acr`, `roles`, `basic` |
| Optional client scopes       | `offline_access` |

### integration-test-client (Confidential + Service Account)

Used by the integration test suite to authenticate via client credentials.

| Setting                      | Value        |
|------------------------------|--------------|
| Public client                | No           |
| Standard flow                | Yes          |
| Direct access grants         | Yes          |
| Service accounts             | Yes          |
| Valid redirect URIs           | `/*`         |

### raid-dumper (Confidential + Service Account)

Machine-to-machine client for bulk data export operations.

| Setting                      | Value        |
|------------------------------|--------------|
| Public client                | No           |
| Service accounts             | Yes          |
| Default client scopes        | `acr`, `roles`, `basic` |

### raid-permissions-admin (Confidential + Service Account)

Used by the API backend to manage per-RAiD permissions in Keycloak via the custom SPI endpoints.

| Setting                      | Value        |
|------------------------------|--------------|
| Public client                | No           |
| Service accounts             | Yes          |
| Default client scopes        | `acr`, `roles`, `basic` |

### raid-federation-harvester (created at boot, signed JWT)

Lets the RAiD Registration Authority's Federation API harvest this instance's public RAiDs
(`GET /raid/all-public`). It is not in `raid-realm.json`: `raid-iam.jar` creates it at every
Keycloak boot in any realm that has a `raid-dumper` role, and puts its settings back if they have
drifted. The client has no secret. The Federation API signs a JWT assertion with a key
held by ARDC, and Keycloak checks it against the Registration Authority's public keys.

| Setting                      | Value        |
|------------------------------|--------------|
| Public client                | No           |
| Service accounts             | Yes (only flow enabled) |
| Client authenticator         | Signed JWT (`client-jwt`), RS256 |
| Keys                         | JWKS URL (default `https://keys.raid.org/federation/jwks.json`) or the key set embedded in `raid-iam.jar` |
| Access token lifespan        | 300 seconds |
| Full scope allowed           | Yes |
| Default client scopes        | The realm's defaults |
| Service account roles        | `raid-dumper` and the realm's default role only; any other role or group is removed at boot |

An agency stops harvesting by **disabling** the client; the boot hook never re-enables it.
Deleting the client does not work, because the next boot recreates it.

Environment variables read by `raid-iam.jar`:

| Variable | Default | Effect |
|---|---|---|
| `RAID_FEDERATION_HARVEST_JWKS_URL` | `https://keys.raid.org/federation/jwks.json` | The JWKS URL to trust. The default is the **production** key set: leave it unset in production. Non-production instances must set it to `https://keys.demo.raid.org/federation/jwks.json`. An invalid value is logged and nothing is provisioned. Log messages show the URL without its query string, fragment or user info, which may hold credentials; the client stores the full URL. |
| `RAID_FEDERATION_HARVEST_USE_JWKS_URL` | `true` | `false` uses the key set embedded in `raid-iam.jar` instead of the URL, for instances that cannot make outbound HTTPS calls. The embedded set is empty until a release ships the Registration Authority's keys. |
| `RAID_FEDERATION_HARVEST_ALLOW_HTTP_JWKS_URL` | `false` | `true` accepts a plain `http` JWKS URL. For local and test rigs only; a warning is logged at every boot. |

At boot, Keycloak checks in the background that the JWKS URL can be fetched and logs a warning
naming it if not.

Design: [`doc/adr/2026-09-30_federation-harvest-client-uses-private-key-jwt.md`](../../doc/adr/2026-09-30_federation-harvest-client-uses-private-key-jwt.md).
Agency guidance (onboarding, default roles, non-production setup, disabling harvesting):
[`doc/reference/federation-harvest-client.md`](../../doc/reference/federation-harvest-client.md).

### Service account role reset (every boot)

At every start Keycloak resets the service accounts of two existing clients, in every realm, to exactly these realm roles (plus the realm's default role, which is kept if present and never granted):

| Client | Allowed realm roles |
| --- | --- |
| `static-page-client` | `raid-dumper` |
| `raid-access-handler` | `raid-access-handler` |

Any other direct realm or client role mapping is removed, the service account leaves every group, and a missing allowed role is granted. The list is fixed in code (`ServiceAccountRoleResetProvisioner`), not configured.

The reset never creates a client or a role, never enables service accounts, and never touches a client's secret or enabled flag. A client that is absent, or has service accounts disabled, is skipped. If an allowed role does not exist in the realm, Keycloak logs an error and leaves that client unchanged. Every outcome, including "nothing changed", is logged at INFO with the prefix `Service account reset:`. Failures are logged per realm and never stop Keycloak starting. Results are logged only after the realm's transaction commits.

The reset limits direct role mappings only. If a kept role is a composite, the roles inside it still reach the client's tokens. After each reset Keycloak expands the kept roles and logs a `WARN` naming any role that is neither allowed nor part of the default role's own contents. It only reports; no composite is changed. What the default role contains is the operator's responsibility.

Role removals made by the reset produce no Keycloak admin events, so the INFO boot log is the audit trail.

### orcid-updater (Confidential, signed JWT, created at boot)

The ORCID updater's own client, which it uses to call the RAiD API. It is not in the realm export. Keycloak creates it at startup when `RAID_ORCID_UPDATER_JWKS_URL` is set in Keycloak's environment to the updater's JWKS URL, for example `https://orcid-updater.example.org/.well-known/jwks.json`. Unset, nothing happens, because the updater is optional for an RA. An invalid URL is logged and ignored.

The updater signs a JWT with its own key (`private_key_jwt`), and Keycloak checks it against the JWKS URL, so the client has no secret anyone needs to copy. Keycloak must be able to reach the URL.

| Setting                      | Value        |
|------------------------------|--------------|
| Client authenticator         | Signed JWT (`client-jwt`), RS256, keys from `RAID_ORCID_UPDATER_JWKS_URL` |
| Public client                | No           |
| Flows                        | Service account only |
| Full scope allowed           | Yes          |
| Default client scopes        | The realm's default client scopes |
| Service account roles        | `contributor-writer` |

The boot hook runs on every start, in every realm that holds the `service-point-user` role, so master is left alone. It creates `contributor-writer` if the realm lacks it, and puts back any of the settings above that have drifted, including a changed JWKS URL. It does not change whether the client is enabled, so disabling it in the admin console sticks. A failure is logged and Keycloak still starts.

## Client Scopes

![Client scopes](images/admin-console/client-scopes.png)

The realm defines several custom client scopes that map user attributes into tokens.

### service_point_group_id

Maps the user's `activeGroupId` attribute to the `service_point_group_id` claim in the access token. This identifies which service point group the user is currently acting on behalf of.

| Mapper field       | Value                              |
|--------------------|------------------------------------|
| Mapper type        | User Attribute                     |
| User attribute     | `activeGroupId`                    |
| Token claim name   | `service_point_group_id`           |
| Claim JSON type    | String                             |
| Multivalued        | No                                 |
| Add to access token | Yes                               |
| Add to ID token    | Yes                                |
| Add to userinfo    | Yes                                |

### user_raids

Maps the user's `userRaids` attribute to the `user_raids` claim. This contains the list of RAiD handles the user has been granted user-level access to.

| Mapper field       | Value                              |
|--------------------|------------------------------------|
| Mapper type        | User Attribute                     |
| User attribute     | `userRaids`                        |
| Token claim name   | `user_raids`                       |
| Claim JSON type    | String                             |
| Multivalued        | Yes                                |
| Add to access token | Yes                               |

### admin_raids

Maps the user's `adminRaids` attribute to the `admin_raids` claim. This contains the list of RAiD handles the user has admin-level access to.

| Mapper field       | Value                              |
|--------------------|------------------------------------|
| Mapper type        | User Attribute                     |
| User attribute     | `adminRaids`                       |
| Token claim name   | `admin_raids`                      |
| Claim JSON type    | String                             |
| Multivalued        | Yes                                |
| Add to access token | Yes                               |

### service_account

Maps session notes (`client_id`, `clientHost`, `clientAddress`) into the token for service account clients. This allows the API to identify which service account made a request.

## Realm Roles

![Realm roles](images/admin-console/realm-roles.png)

| Role                  | Description                                                       |
|-----------------------|-------------------------------------------------------------------|
| `service-point-user`  | Can mint and manage RAiDs within their service point group         |
| `group-admin`         | Can manage members and settings of their service point group       |
| `operator`            | System operator with cross-group administrative access             |
| `raid-user`           | Basic RAiD access role                                            |
| `raid-admin`          | Administrative RAiD access role                                   |
| `raid-dumper`         | Permission to perform bulk data export                            |
| `pid-searcher`        | Permission to search PIDs                                         |
| `contributor-writer`  | Reads RAiDs naming a contributor and sets contributor status; created at boot for the `orcid-updater` client |

See [Role Permissions](role-permissions.md) for a detailed breakdown of what each role can do.

## Groups

![Groups](images/admin-console/groups.png)

Groups represent **service point organisations** — the entities that mint and manage RAiDs. Each group has a `groupId` attribute that serves as its unique identifier (matching the group's Keycloak UUID).

| Group                    | groupId (UUID)                           |
|--------------------------|------------------------------------------|
| Test Group               | `9ef4102f-c58f-480b-a8e1-de6a72a19884`   |
| University of Queensland | `ba0b01a6-726f-464f-b501-454a10096826`   |
| raid-au                  | `169bd3f3-dd42-4ac0-b89a-fb49648e5eff`   |

Users are associated with groups and have an `activeGroupId` attribute that determines which group they are currently acting on behalf of. See [Service Point Group ID](service-point-group-id.md) for details on how this works.

## Users

![Users](images/admin-console/users.png)

### Test Users

| Username                     | Roles                                         | Active Group             | Password   |
|------------------------------|-----------------------------------------------|--------------------------|------------|
| `raid-test-user`             | `service-point-user`, `pid-searcher`          | raid-au                  | `password` |
| `uq-test-user`               | `service-point-user`                          | University of Queensland | `password` |
| `raid-operator`              | `operator`                                    | (none)                   | `password` |
| `raid-au-group-admin`        | `group-admin`, `service-point-user`           | raid-au                  | `password` |
| `raid-au-pending-user`       | (none — raw, self-joined member of raid-au)   | raid-au                  | `password` |
| `raid-au-unapproved-admin`   | `group-admin` (raw, self-joined member of raid-au, never approved — see RAID-608) | raid-au | `password` |

### User Attributes

Users can have the following custom attributes:

| Attribute       | Description                                                        |
|-----------------|--------------------------------------------------------------------|
| `activeGroupId` | UUID of the group the user is currently acting on behalf of        |
| `userRaids`     | Multivalued list of RAiD handles the user has user access to       |
| `adminRaids`    | Multivalued list of RAiD handles the user has admin access to      |

These attributes are mapped into the access token via the corresponding client scopes.

## Login Page

The end-user login page for the `raid` realm:

![Login page](images/admin-console/login-page.png)

In deployed environments, this page uses the `raid-custom` or `ardc-branding` theme. The local development instance uses the default Keycloak theme.

## Identity Providers

No identity providers are configured in the local development environment. In deployed environments, SAML identity providers are configured via [SATOSA](../sso/) to federate with AAF/eduGAIN institutions.
