# RAID Role-Based Access Control (RBAC) Documentation

This document outlines the role-based permissions system for the RAID API and IAM components, detailing what actions various roles can perform.

## System Overview

The RAID system uses a multi-layered authorization approach combining:
- **Role-based access control** via JWT tokens
- **Service point ownership** validation
- **Specific RAID permissions** via JWT claims
- **Embargo protection** for restricted content

## Role Definitions and Permissions

### 1. **operator** (OPERATOR_ROLE)
**Highest privilege level - Full system access**

**Permissions:**
- Full read access to all RAIDs (including embargoed content)
- Complete service point management (GET, PUT, POST on `/service-point/**`)
- Can perform any operation without additional authorization checks
- Not subject to embargo restrictions
- Bypasses service point ownership requirements

### 2. **raid-admin** (RAID_ADMIN_ROLE)  
**Administrative access to specific RAIDs**

**Permissions:**
- Create new RAIDs (`POST /raid/**`)
- Read access to specific RAIDs listed in `admin_raids` JWT claim
- Write access to specific RAIDs listed in `admin_raids` JWT claim
- Read access to open-access RAIDs owned by their own service point (via `service_point_group_id` JWT claim)
- Embargoed RAIDs: can read those listed in `admin_raids`; cannot read other embargoed RAIDs from their service point unless they also hold `service-point-user`

**Managed by:** Service point users can grant/revoke raid-admin role to users

### 3. **contributor-writer** (CONTRIBUTOR_WRITER_ROLE)
**Special role for contributor data management**

**Permissions:**
- Full read access to all RAIDs (including embargoed content)
- Patch access to all RAIDs (`PATCH /raid/**`)
- Not subject to embargo restrictions
- Can modify contributor information across all RAIDs

### 4. **service-point-user** (SERVICE_POINT_USER_ROLE)
**Service point-based access control**

**Permissions:**
- Create new RAIDs (`POST /raid/**`)
- Read access to RAIDs owned by their service point (via `service_point_group_id` JWT claim), **including embargoed RAIDs**
- Write access to RAIDs owned by their service point
- Patch access to RAIDs owned by their service point
- Read access to service point information (`GET /service-point/**`)
- Can grant/revoke `raid-admin` role to other users
- Cannot access RAIDs owned by any other service point, embargoed or not

**Authorization mechanism:** JWT token must contain `service_point_group_id` claim matching the service point that owns the RAID

### 5. **raid-user** (RAID_USER_ROLE)
**Limited access to specific RAIDs**

**Permissions:**
- Read access to specific RAIDs listed in `user_raids` JWT claim
- Write access to specific RAIDs listed in `user_raids` JWT claim
- Embargoed RAIDs: can read those listed in `user_raids`; no access to any other embargoed RAID

**Managed by:** Users with `raid-permissions-admin` client role can add/remove RAID access

### 6. **pid-searcher** (PID_SEARCHER_ROLE)
**Specialized role for identifier searches**

**Permissions:**
- Read access to RAIDs only when performing PID searches (queries with `contributor.id` or `organisation.id` parameters)
- Cannot access general RAID endpoints without search parameters
- Subject to embargo restrictions

### 7. **raid-dumper** (RAID_DUMPER_ROLE)
**Bulk data access for system operations**

**Permissions:**
- Access to bulk public RAID data (`GET /raid/all-public`)
- Public service point fields (`GET /service-point/public`: `id`, `name`, `identifierOwner`)
- Full service point records (`GET /service-point/**`), until that grant is removed
- Typically used for data export/backup operations

### 8. **raid-upgrader** (RAID_UPGRADER_ROLE)
**System maintenance and upgrade operations**

**Permissions:**
- Access to upgrade-related endpoints:
  - `GET /upgradable/all` - List upgradable RAIDs
  - `POST /upgrade` - Perform upgrades
  - `POST /raid/post-to-datacite` - DataCite operations
- Access to bulk public RAID data (`GET /raid/all-public`)

### 9. **service-point-admin:\<groupId\>** (scoped service point admin)
**Admin authority over a single service point** (RAID-712)

Dynamic realm roles named `service-point-admin:<groupId>`, where `<groupId>` is the Keycloak group UUID of the service point (the same value as the group's `groupId` attribute, the `service_point_group_id` JWT claim, and the `service_point.group_id` database column).

**Permissions:**
- Manage members of that specific service point via the IAM group SPI: grant/revoke `service-point-user`, add/remove other service point admins, list group members
- No admin authority over any other service point, even if the user is a member of it

**Lifecycle:**
- Created automatically (create-if-absent) when a group is created via the IAM group SPI; the creating user is granted the scoped role
- Granted/revoked alongside the flat `group-admin` role (dual-write) while the transition to scoped roles is in progress
- Backfilled automatically at every Keycloak boot for existing holders of the flat `group-admin` role (RAID-884, see the deployment note below)

**Relationship to the legacy `group-admin` role:** the flat `group-admin` realm role historically made a user an admin of *every* group they belonged to. During the transition, the SPI honours the flat role as a fallback (flat `group-admin` + group membership) when the `flat-group-admin-fallback` setting is enabled. Once the RAiD app consumes scoped roles, the fallback will be disabled and the flat role removed.

**Deployment note:** the scoped roles are provisioned automatically, with no operator action, on every Keycloak boot (RAID-884). `ServicePointAdminRoleBootstrapper` registers a listener for Keycloak's `PostMigrationEvent` from the group SPI's `postInit` hook; the listener runs the idempotent backfill against every realm, granting `service-point-admin:<groupId>` for each group a flat `group-admin` user is an *approved* member of (preserving current effective access). Realms with no flat `group-admin` role, such as `master`, are a no-op.

Because this ships inside `raid-iam.jar`, it runs identically on any platform a Registration Agency deploys onto, which is what the no-manual-deployment-steps NFR requires. There is nothing to run by hand, and nothing in any deployment procedure should depend on the migration endpoint.

Two things it does *not* do, both deliberate:
- It does not create a scoped role for a service point group that has no flat `group-admin` member. Such a role would have no holders and grant nothing; groups created through the SPI get theirs at creation time.
- It does not narrow the breadth of the backfill. A flat `group-admin` who is an approved member of several groups gains the scoped role for all of them, exactly as the flat role already allowed. Pruning that over-grant is separate work and must not happen as a side effect of a boot-time backfill.

`POST /realms/raid/group/migrate-service-point-admins` (RAID-721) still exists and runs the same shared code, but it is now a **redundant safety net** for an operator who needs to re-run the backfill without a restart, not the provisioning mechanism. Relying on it as the mechanism was the bug fixed by RAID-884: the step was documented but never performed in ARDC's production, leaving the RAID-827 self-serve credential feature inert there.

`iam/realms/raid-realm.json` seeds the scoped roles for the two local dev groups, but it is imported on first boot of a local dev stack only and is not a deployment mechanism for any environment.

### 10. **raid-access-handler** (RAID_ACCESS_HANDLER_ROLE)
**Bulk embargoed RAID data for the static site build**

**Permissions:**
- Access to bulk embargoed RAID data (`GET /raid/all-embargoed`)

## Static Site Build Clients

The static site build (`raid-agency-app-static`) uses two client credentials
service accounts. Their client IDs come from `iamClientId` and
`raidDumperClientId` in `raid-agency-app-static/public/app-config.json`.

| Client | Calls | Role that allows it |
|---|---|---|
| `static-page-client` | `GET /raid/all-public` (`scripts/fetch-raids.js`) | `raid-dumper` |
| `static-page-client` | `GET /service-point/` (`scripts/fetch-sp.js`) | `raid-dumper` |
| `raid-access-handler` | `GET /raid/all-embargoed` (`scripts/fetch-embargoed-raids.js`) | `raid-access-handler` |

The role rules are in `api-svc/raid-api/src/main/java/au/org/raid/api/config/SecurityConfig.java`.
`fetch-sp.js` always uses the `static-page-client` token, including when
`fetch-embargoed-raids.js` looks up service point names during a full build.

Keycloak resets both service accounts at every start, to `raid-dumper` and
`raid-access-handler` respectively, plus the realm's default role. Any other role
or group membership is removed. See
[Service account role reset](keycloak-configuration.md#service-account-role-reset-every-boot)
and `iam/src/main/java/au/org/raid/iam/provider/serviceaccount/ServiceAccountRoleResetProvisioner.java`.

Neither client can call `GET /service-point/{id}` once two further changes land:
the static site must read service points from `GET /service-point/public`, and
`raid-dumper` must lose `GET /service-point/**`. Until then `raid-dumper` still
allows it.

The embargo-expiry Lambda uses a different client, `access-handler`, which the
start-up reset does not cover.

## Special Authorization Cases

### Embargo Protection
- **Embargoed RAIDs** (access type = embargoed) are hidden from the public and from callers with no relationship to the RAID
- `operator` and `contributor-writer` can read all embargoed RAIDs
- `service-point-user` can read embargoed RAIDs owned by their own service point, through both `GET /raid` (list) and `GET /raid/{handle}`. Owners need this to manage their own RAIDs during the embargo period (decided in RAID-521, confirmed in RAID-929)
- `raid-admin` and `raid-user` can read embargoed RAIDs explicitly listed in their `admin_raids` / `user_raids` claims
- A `raid-admin` without `service-point-user` sees only the open-access RAIDs of their service point, beyond those in `admin_raids`
- Implementation: `RaidRepository.findAllViewable` (list) and `RaidAuthorizationService.createReadAccessManager` (single RAID). Embargo is identified by the COAR access type `c_f1cf`; open access is `c_abf2`

### Service Point Ownership
- Authorization based on matching `service_point_group_id` JWT claim with RAID's owning service point
- Service point ownership is verified through the ServicePointService
- Users must have appropriate service point user role

### JWT Claims Used
- `service_point_group_id` - Links user to a specific service point
- `admin_raids` - Array of RAID handles user can administer
- `user_raids` - Array of RAID handles user can access
- `realm_access.roles` - User's assigned roles

## Public Endpoints (No Authentication Required)
- Swagger UI (`/swagger-ui*/**`)
- Documentation (`/docs/**`)  
- Health checks (`/actuator/**`)
- Error pages (`/error`)
- OPTIONS requests for CORS

## IAM Permission Management

### Client Role: `raid-permissions-admin`
**Can manage user RAID permissions:**
- Add users to specific RAIDs (`POST /raid-user`)
- Remove users from specific RAIDs (`DELETE /raid-user`)
- Add admin permissions to specific RAIDs (`POST /admin-raids`)

### User Attributes Managed
- `userRaids` - List of RAID handles the user can access
- `adminRaids` - List of RAID handles the user can administer

## Security Features

1. **Path-based authorization** - RAID handles extracted from URL paths
2. **JWT token validation** - All authenticated endpoints require valid JWT
3. **Role hierarchy enforcement** - Higher privilege roles can perform lower privilege actions
4. **CORS protection** - Configured allowed origins for web access
5. **Exception handling** - Graceful handling of missing resources/permissions

## Access Control Matrix

| Role | Create RAID | Read RAID | Write RAID | Patch RAID | Service Point Mgmt | Bulk Operations | Upgrade Ops |
|------|-------------|-----------|------------|------------|-------------------|----------------|-------------|
| operator | ✓ | ✓ (all) | ✓ (all) | ✓ (all) | ✓ | ✓ | ✓ |
| contributor-writer | ✗ | ✓ (all) | ✗ | ✓ (all) | ✗ | ✗ | ✗ |
| service-point-user | ✓ | ✓ (owned, incl. embargoed) | ✓ (owned) | ✓ (owned) | ✓ (read) | ✗ | ✗ |
| raid-admin | ✓ | ✓ (specific, incl. embargoed; owned open-access) | ✓ (specific) | ✗ | ✗ | ✗ | ✗ |
| raid-user | ✗ | ✓ (specific, incl. embargoed) | ✓ (specific) | ✗ | ✗ | ✗ | ✗ |
| pid-searcher | ✗ | ✓ (search only) | ✗ | ✗ | ✗ | ✗ | ✗ |
| raid-dumper | ✗ | ✓ (bulk public) | ✗ | ✗ | ✗ | ✓ | ✗ |
| raid-upgrader | ✗ | ✓ (bulk public) | ✗ | ✗ | ✗ | ✓ | ✓ |
| raid-access-handler | ✗ | ✓ (bulk embargoed) | ✗ | ✗ | ✗ | ✓ | ✗ |

*Note: "specific" means only RAIDs listed in user's JWT claims; "owned" means RAIDs belonging to user's service point*