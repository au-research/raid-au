# RAID-985: least-privilege roles for the static site build clients

## What changed

* **Start-up role reset in `raid-iam.jar`.** Every time Keycloak starts, it
  resets two service accounts to exactly these realm roles, plus the realm's
  default role if the account holds it:

  | Client | Allowed realm roles |
  |---|---|
  | `static-page-client` | `raid-dumper` |
  | `raid-access-handler` | `raid-access-handler` |

  Every other direct realm or client role is removed, the service account leaves
  every group, and a missing allowed role is granted. The hook never creates a
  client, role or service account, and never changes a secret or a client's
  enabled flag. If an allowed role doesn't exist in the realm, it logs an error
  and leaves that client unchanged. A WARN names any role that still reaches the
  token through a composite of a kept role. Every outcome is logged at INFO after
  the transaction commits. Code:
  `iam/src/main/java/au/org/raid/iam/provider/serviceaccount/`, registered from
  `ClientCredentialControllerResourceProviderFactory.postInit`.
* **Probe:** `iam/probe/static-client-roles/` is a read-only script. It mints each
  client's token with the Deploy-Static credentials, prints its roles and checks
  the endpoints the build uses.
* **Docs:**
  * `iam/doc/keycloak-configuration.md` has a new "Service account role reset" section.
  * In `iam/doc/keycloak-production-clients.md`, findings 3 and 4 are marked resolved.
  * `iam/doc/role-permissions.md` gains the missing `raid-access-handler` role and a
    "Static Site Build Clients" section.

## Why

Both clients hold `operator` and other roles the static site build doesn't need,
and their secrets are stored in plain text in the Deploy-Static buildspecs. Roles
in prod tokens on 16 December 2026:

* `raid-access-handler`: group-admin, operator, raid-access-handler, raid-dumper,
  raid-upgrader, raid-user, service-point-user
* `static-page-client`: operator, raid-dumper, service-point-user

The build needs only `GET /raid/all-public` and the service point list
(`static-page-client`) and `GET /raid/all-embargoed` (`raid-access-handler`).

## Decisions

* **Automated, not a manual Keycloak edit** (Rob, 16 December 2026). The roles had
  been set by hand with no record. A start-up reset can't drift and needs no
  deployment step.
* **The client and role list lives in code**, not an environment variable. The
  static site code that decides what roles are needed is in the same repository,
  and an environment variable would need a CDK change and deploy per environment.
* **No proposal document.** The design reuses the federation harvester's existing
  start-up role reset, so it was built directly. The proposal PR (#842) was closed.
* **`access-handler` is out of scope.** The embargo-expiry Lambda uses a different
  client from `raid-access-handler`. It is covered by RAID-932, and in prod it
  already holds only `raid-access-handler`.

## Still to do

* **The 403 on `GET /service-point/{id}`.** It needs two changes under RAID-980:
  first re-apply RAID-1022 (revert `947fd303`) so the static site reads
  `GET /service-point/public`, then RAID-1025, which removes `raid-dumper` from
  `GET /service-point/**`. The prod API has served `/service-point/public` since
  at least 16 December 2026 (200, 27 entries, public fields only), so RAID-1022
  can be re-applied now.
* **Verification after release.** Run the probe in test and demo once `main`
  deploys there, and in stage and prod after the release. The expected output is
  in the probe's README.

## Verification

* `./gradlew :iam:test`: 319 passed, 0 failed.
* `./gradlew :iam:intTest`: 28 passed, 0 failed. This includes a real-Keycloak
  test of the reset, an unlisted client left alone, the token's
  `realm_access.roles`, a second restart changing nothing, a disabled client
  staying disabled, and the composite-role WARN.
* Baseline from the probe in test, before the change: both clients get 200 on
  `GET /service-point/20000001`.

## Links

* JIRA: [RAID-985](https://ardc.atlassian.net/browse/RAID-985) (parent epic
  [RAID-739](https://ardc.atlassian.net/browse/RAID-739))
* Sub-tasks:
  * [RAID-1127](https://ardc.atlassian.net/browse/RAID-1127): start-up role reset,
    PR https://github.com/au-research/raid-au/pull/843
  * [RAID-1128](https://ardc.atlassian.net/browse/RAID-1128): docs,
    PR https://github.com/au-research/raid-au/pull/844
* Story PR: https://github.com/au-research/raid-au/pull/845
