# RAID-994: Register the DOI last when minting a RAiD

- Bug: [RAID-994](https://ardc.atlassian.net/browse/RAID-994) (no sub-tasks)
- Pull request: [#869](https://github.com/au-research/raid-au/pull/869)

## What changed

`RaidService.mint` now registers the DOI at DataCite as the last step before the commit. The order is: save, ingest, materialised metadata, Keycloak `admin_raids`, then DataCite.

- `mint` is no longer `@Transactional`. Each attempt runs in its own transaction through `TransactionTemplate`.
- When the generated handle is taken, the attempt rolls back and the mint is retried with a new handle (up to 2 retries, as before). A handle is taken when DataCite answers 422, or when the save fails with `DuplicateKeyException` (`raid_pkey`).
- The save runs before the Keycloak call. If a handle belongs to another RAiD, the save fails first, so a user is never given admin rights on a RAiD that isn't theirs.

## Why

Mint used to register the DOI first. If a later step failed, the database rolled back but the DOI stayed registered at DataCite with no RAiD behind it. DataCite only lets you delete draft DOIs, and mint sends `register` or `publish`, so the DOI could not be cleaned up.

The ticket named the ORCID integration call as the cause. That call has since moved to after the commit and no longer throws. The Keycloak call and the database writes could still fail after the DOI was registered.

## Decision

Rob chose "DataCite last" on 2026-12-29. Two other options were not taken:

- Draft, then publish: create a draft DOI in the transaction, delete it on rollback, and publish after the commit, with the resync worker as the fallback. This closes the gap completely but means two DataCite calls per mint.
- Log only: leave the order alone and log orphaned DOIs. This does not fix the bug.

## Tests

- Unit (`RaidServiceTest`): order of the mint steps. No DataCite call when the save or Keycloak fails. Retry with a new handle after a 422 and after a duplicate key. Give up after 3 attempts. No retry on other 4xx.
- Unit (`RaidControllerTest`): when every handle is taken, the `DuplicateKeyException` comes back as a generic 500 with no database detail.
- Integration (`DataciteErrorIntegrationTest`): after a DataCite error during mint, no RAiD with that title is stored.
- Integration (`DataciteErrorIntegrationTest`): two tests register their own MockServer expectation that answers the DataCite mint with 422. Answered once, the mint retries with a new handle and stores the RAiD once. Answered every time, the mint gives up after 3 attempts with a 502 and stores nothing.
- The duplicate-key retry has unit tests only. The integration suite is black-box and can't make the API generate a handle that is already saved.
- Full unit and integration suites pass locally (intTest: 286 tests, 0 failures, 16 skipped).

## Remaining

- If the commit fails after DataCite has answered, the DOI is still left behind. This window is now very small.
- If DataCite fails or returns 422, the handle stays in the user's `admin_raids` in Keycloak. No RAiD has that handle, and none can get it later.
