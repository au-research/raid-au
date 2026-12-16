# RAID-985: least-privilege roles for the static site build clients (proposal)

- JIRA: [RAID-985](https://ardc.atlassian.net/browse/RAID-985) (Story), parent [RAID-739](https://ardc.atlassian.net/browse/RAID-739)
- Related: [RAID-980](https://ardc.atlassian.net/browse/RAID-980), [RAID-1022](https://ardc.atlassian.net/browse/RAID-1022), [RAID-1025](https://ardc.atlassian.net/browse/RAID-1025), [RAID-932](https://ardc.atlassian.net/browse/RAID-932), [RAID-884](https://ardc.atlassian.net/browse/RAID-884), [RAID-982](https://ardc.atlassian.net/browse/RAID-982)
- Status: draft for review, 16 December 2026
- PR: [#842](https://github.com/au-research/raid-au/pull/842)

Labels used below: **Verified** means checked against `origin/main` source (`66eaa13a`) or the live environment on 16 December 2026. **Unverified** means an assumption that still needs confirming.

## Recommendation

Add a boot hook to `raid-iam.jar` that resets the service accounts of `static-page-client` and `raid-access-handler` to exactly the roles the static site build needs, every time Keycloak starts:

| Client | Allowed realm roles | Why |
|---|---|---|
| `static-page-client` | `raid-dumper` | `GET /raid/all-public` and `GET /service-point/public` |
| `raid-access-handler` | `raid-access-handler` | `GET /raid/all-embargoed` |

The hook also keeps the realm's default role composite (`default-roles-raid`) and removes every other direct realm or client role and every group membership. It never creates a client: a realm without these clients is left alone, so other agencies are unaffected.

Keep the client-to-roles list in code, not in an environment variable. See [Where the list lives](#5-where-the-list-lives).

This follows the decision of 16 December 2026 (Rob) that the change must be automated, not made by hand in Keycloak.

## 1. What each client calls

Both clients belong to the static site build (`raid-agency-app-static`). The embargo-lifting Lambda is a different client.

- **Verified (source).** `raid-agency-app-static/public/app-config.json` sets `iamClientId: static-page-client` and `raidDumperClientId: raid-access-handler`. Each environment's Deploy-Static buildspec sets the same two client IDs.
- **Verified (source).** `scripts/fetch-raids.js` gets a `static-page-client` token and calls `GET /raid/all-public`. `scripts/fetch-sp.js` fetches service points with that same token (`config.bearerToken`), currently from `GET /service-point/` because RAID-1022 was reverted (`947fd303`).
- **Verified (source).** `scripts/fetch-embargoed-raids.js` gets a `raid-access-handler` token and calls only `GET /raid/all-embargoed`. It looks up service point names through `fetchAllServicePoints`, which uses the `static-page-client` token, not its own.
- **Verified (source).** The API's rules in `SecurityConfig.java`:
  - `GET /raid/all-public`: `raid-dumper` or `raid-upgrader`
  - `GET /raid/all-embargoed`: `raid-access-handler`
  - `GET /service-point/public`: `raid-dumper`, `service-point-user` or `operator`
  - `GET /service-point/**`: `service-point-user`, `operator` or `raid-dumper` (RAID-1025 removes `raid-dumper`)
- **Verified (live).** The embargo-lifting Lambda (`Prod-Api-AccessHandlerFunction…`) authenticates as `access-handler`, not `raid-access-handler`. In prod its token holds only `raid-access-handler`. It is out of scope here and is covered by RAID-932.

So once the static site reads `/service-point/public`, `static-page-client` needs only `raid-dumper`, and `raid-access-handler` needs only `raid-access-handler`. After RAID-1025, neither can read `GET /service-point/{id}`.

## 2. Roles held today

**Verified (live).** I minted a `client_credentials` token for each client with the credentials in each environment's Deploy-Static buildspec, and decoded `realm_access.roles`. `default-roles-raid`, `offline_access` and `uma_authorization` are left out of the table because every account carries them.

| Env | `static-page-client` | `raid-access-handler` |
|---|---|---|
| test | operator, raid-admin, raid-dumper, service-point-user | operator, raid-access-handler |
| stage | operator, raid-access-handler, service-point-user | none |
| prod | operator, raid-dumper, service-point-user | group-admin, operator, raid-access-handler, raid-dumper, raid-upgrader, raid-user, service-point-user |

- **Verified (live, test only).** In test, `service-account-static-page-client` also belongs to the groups `/University of Queensland` and `/raid-au`. Group membership in stage and prod was not read (see the note below).
- **Verified (live).** `GET /service-point/public` returns 200 in prod with the prod `static-page-client` token: 27 entries, keys exactly `id`, `identifierOwner` and `name`. The prod API is ready for the static site to move.
- Stage's roles do not match what the build needs, and the stage static build is failing. Rob decided on 16 December 2026 not to pursue that here. The hook would correct stage's roles as a side effect.

Note: the master admin password in Secrets Manager (`keycloak-credentials`) works in test but was rejected in stage. Prod's was not tried, to avoid an admin lockout. That is why stage and prod were read through the clients' own tokens, which show effective realm roles but not group membership or client roles.

## 3. How production roles are applied today

- **Verified (source).** `iam/doc/keycloak-production-clients.md` (finding 8) records that production clients and their roles are not in version control. Neither realm import file matches production, and `iam/realms/raid-realm.json` is imported only on a local first boot.
- So these roles have been set by hand. The story's "No manual migrations" requirement rules that out for the fix.

## 4. Design

### 4.1 Mechanism

Use Keycloak's `PostMigrationEvent`, as RAID-884 (`ServicePointAdminRoleBootstrapper`) and RAID-982 (`FederationHarvestClientBootstrapper`) do. See `doc/adr/2026-09-11_boot-time-role-provisioning-via-postmigrationevent.md`. It fires on first boot and on every restart, after realm import and before Keycloak accepts traffic.

The role reset reuses the pattern in `FederationHarvestClientProvisioner`, which already keeps the harvester's service account at `raid-dumper` only:

1. For each realm, and each client on the list:
   - If the client does not exist, or has no service account, do nothing.
   - If any allowed role does not exist in the realm, log an error and leave that client unchanged. Never create a role.
2. Remove the service account from every group.
3. Remove every direct realm and client role mapping except the allowed roles and the realm's default role.
4. Grant any allowed role that is missing.
5. Log at INFO what changed. Log at INFO, not DEBUG, when nothing changed too, so a run that did nothing can be told apart from a hook that never ran (the RAID-884 observability gap).

The rules from the ADR apply: be idempotent, catch and log failures per realm so startup never stops, and do not configure a realm name.

### 4.2 What the hook does not do

- It does not create, enable or disable a client, or touch client secrets.
- It does not change what `default-roles-raid` contains. **Unverified:** that the composite holds only `offline_access` and `uma_authorization` in stage and prod. It does in test, and the decoded tokens in stage and prod show nothing else that could come from it. The probe in section 7 confirms this after rollout.
- It does not touch `access-handler` (RAID-932) or any other client.

### 4.3 Removal is one-way

A role the hook removes is not restored if the image is rolled back. If the static build turns out to need a removed role, the fix is a new image with a changed list, or a manual grant as an emergency step. The rollout order in section 6 keeps that risk low.

## 5. Where the list lives

| | A: in code (recommended) | B: environment variable |
|---|---|---|
| Change process | One PR in `raid-au`, reviewed with the static site code that needs the roles | A `raid-au` PR plus a `raido-v2-aws-private` CDK change for the IamService in every environment |
| Deployment | Ships with the `raid-iam` image through Build-Push-Deploy-V2 | Needs `npx cdk deploy` of the IAM stack per environment, before or with the image |
| Other agencies | No effect: they have no such clients | No effect unless they set the variable |
| Risk of misconfiguration | Low: the list is in a unit test | A typo can strip roles from the wrong client, or skip the reset without anyone noticing |
| Flexibility | A change needs a release | A change needs a CDK deploy |

I recommend **A**. Earlier I leaned towards B, because these clients exist only in ARDC's deployment. Two things changed my mind. First, the roles each client needs are set by the static site code in the same repository, so a change to the calls and its roles can be reviewed in one PR. Second, B adds a CDK change and per-environment deploy that do not exist today. The client IDs are already ARDC-specific names in this repository (`app-config.json`), so building them into the hook adds nothing new.

## 6. Rollout order

The prod static build runs hourly from `main` with no approval step. It broke in November when it moved to `/service-point/public` before the prod API did. These steps avoid a repeat:

1. **Re-apply RAID-1022** by reverting `947fd303`. The prod API now serves `/service-point/public` (section 2), so this is unblocked. It belongs to RAID-980.
2. **Confirm a prod Deploy-Static build succeeds** on `/service-point/public`.
3. **RAID-1025** removes `raid-dumper` from `GET /service-point/**`. It also belongs to RAID-980, and its own condition still applies: both prod dumpers must be redeployed first.
4. **Merge the boot hook.** `main` deploys to test and demo automatically. Check both with the probe.
5. **Release to stage and prod** through the normal approval gate. Check prod with the probe and a successful Deploy-Static build.

Steps 4 and 5 do not strictly depend on step 3. Without RAID-1025, `static-page-client` keeps `raid-dumper`, so it can still read `/service-point/{id}` until RAID-1025 lands. The acceptance criteria's 403 checks pass only after both.

## 7. Testing

- **Unit tests** for the provisioner and bootstrapper, in the style of `FederationHarvestClientProvisionerTest`:
  - extra roles and groups are removed
  - a missing allowed role is granted
  - the default role is kept
  - a missing client is a no-op
  - a missing allowed role leaves the client unchanged
  - a failure in one realm does not stop the others
- **Real-Keycloak integration tests** in `iam/src/intTest` (Testcontainers, as RAID-982 did):
  - boot a realm whose clients hold extra roles and groups, and check the reset
  - restart and check that nothing changes the second time
  - mint a token and check its `realm_access.roles`
- **Static site:** the existing Vitest coverage for `fetch-sp.js` returns with the RAID-1022 re-apply. It mocks the API, so it cannot catch an environment mismatch; step 2 of the rollout covers that.
- **One-off verification** in test and prod: the probe script used for section 2, kept at `iam/probe/static-client-roles/`, plus the API calls from the acceptance criteria (`GET /service-point/20000001` returns 403 for each client's token).

## 8. Proposed sub-tasks

1. **IAM: boot hook that resets the two clients' roles, with unit tests.**
2. **IAM: real-Keycloak integration tests for the hook.**
3. **Docs:** update `iam/doc/keycloak-production-clients.md` (findings 3 and 4) and `iam/doc/role-permissions.md`.
4. **One-off verification** in test and prod after release, recorded on the story.

Re-applying RAID-1022 and RAID-1025 stay under RAID-980.

## 9. Open questions for review

1. Approve option A (list in code) over option B (environment variable)?
2. Should the hook also leave groups for these two clients, as the harvester does? I recommend yes. Groups carry roles and, with `service-point-user`, group-based access. Neither client needs a group.
