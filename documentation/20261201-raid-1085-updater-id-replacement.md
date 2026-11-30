# RAID-1085: updater replaces the typed iD with the authenticated iD

- Story: [RAID-976](https://ardc.atlassian.net/browse/RAID-976)
- Sub-task: [RAID-1085](https://ardc.atlassian.net/browse/RAID-1085)
- Depends on: [RAID-1084](https://ardc.atlassian.net/browse/RAID-1084) (ETag and If-Match on PATCH, PR #811)
- PR: [#812](https://github.com/au-research/raid-au/pull/812)

## Why

A researcher can sign in to ORCID as a different iD (B) from the one the
minter typed (A). Since the 2026-11-30 decision on RAID-976, the RAiD is then
updated to name B. RAID-1084 gave `PATCH /raid/{prefix}/{suffix}` an
`If-Match` version check and duplicate validation. This change makes the
updater use them.

## What changed (orcid-updater)

- **Work queue:** new work kind `ID_REPLACEMENT`, keyed by invitation id
  (migration `V6__id_replacement_work.sql` widens the `work_item_kind` check).
  The log describes it as `ID_REPLACEMENT for invitation <id>`, never by iD.
- **Sign-in:**
  - When ORCID returns the typed iD, nothing changes (status and RAiD sync are queued).
  - When it returns a different iD, sign-in queues the replacement and the
    typed iD's status, in the transaction that records the sign-in.
  - The signed-in iD's status waits for the replacement, because the RAiD API
    has no contributor with that iD until a RAiD names it.
- **`IdReplacementService`:**
  1. Reads the RAiD with its ETag.
  2. Replaces the typed iD in that one RAiD's contributor list. iDs are
     compared bare, and the RAiD's own ORCID URL prefix is kept.
  3. PATCHes the list with `If-Match`.
  4. On 412, reads again and retries, up to three times. After that, or if
     the API can't be reached, the work item backs off as usual.
  5. A 400 (for example, B already on the RAiD) is not retried. It is logged
     as a WARN naming only the RAiD handle.
  6. If the typed iD is already gone, or the RAiD isn't found, nothing is sent.
  7. Every outcome is counted in `orcid.updater.id.replacements` (tag `outcome`).
  8. After any outcome it queues the signed-in iD's status and the RAiD sync.
- **`RaidServiceClient`:**
  - `findRaidForUpdate` returns the body and ETag. A missing ETag is treated
    as unavailable, so the queue retries.
  - `patchContributors` maps 412, 400 and 404 to outcomes. The API's
    response body is never logged.
- **Docs:** the ADR (`doc/adr/2026-10-23_per-ra-orcid-updater.md`) and
  `doc/architecture/orcid-updater-communication.md` describe the behaviour.

## Tests

- Unit: 279 passed, 0 failed. New: `IdReplacementServiceTest`,
  `RaidServiceClientTest$ConditionalUpdate`, plus `WorkProcessorTest` and
  `SignInServiceTest` cases.
- intTest (local, Testcontainers): 56 passed, 1 skipped (the ORCID sandbox
  test, gated on a token file). New: `WorkQueueIntTest` replacement cases
  through the real V6 migration and invitation query. `SignInFlowIntTest`
  was updated for the new queueing.
- Compiles with `--release 17`.

## Notes

- The metric is registered but the updater exposes only the health
  endpoint, so nothing scrapes it yet. Exposing metrics and alerting is the
  separate monitoring follow-up.
- Rolling deploys: an older updater instance can't read the new
  `ID_REPLACEMENT` kind. If it claims one, its whole batch fails until the
  claim times out and a new instance takes it.
