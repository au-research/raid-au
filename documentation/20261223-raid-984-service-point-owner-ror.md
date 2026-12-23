# RAID-984: Reject a service point owner that is not a ROR

- Story: [RAID-984](https://ardc.atlassian.net/browse/RAID-984) (no sub-tasks)
- Pull request: [#860](https://github.com/au-research/raid-au/pull/860)

## What changed

`POST /service-point/` and `PUT /service-point/{id}` now return 400 unless `identifierOwner` is a full ROR URL (`https://ror.org/` followed by 9 lower-case letters or digits) for a ROR that exists.

- `ServicePointValidator` (new) holds the rule. A missing value gives `notSet`, a malformed value gives `invalidValue`, and a well-formed ROR that ror.org answers 404 for gives `notFound`. All three are a 400 `ValidationFailureResponse` with `fieldId: identifierOwner`.
- If ror.org can't be reached or returns anything other than a clean 200 or 404, the API answers 503 (`ResolverUnavailable`), as `OrganisationValidator` does for organisations on a RAiD. The check uses `RorClient.exists()`, so it shares that method's cache and its stub.
- `ServicePointService.create` and `update` call the validator first. On create, this happens before the DataCite repository is made, so a rejected request leaves nothing behind.
- Reads are unchanged.

## Why

The service point owner is public. It drives attribution in the Federation API and the Zenodo dump, but before this change only the agency app form checked it.

It also already depended on ror.org, later and in a worse place. `IdFactory` copies the service point's owner into every new RAiD, and publishing to DataCite looks up that owner's name on ror.org (`DatacitePublisherFactory`). A well-formed ROR that doesn't exist was therefore accepted on save and then failed every mint for the service point. Checking existence on save catches the mistake once, with the operator who can fix it.

## Decision

Rob decided on 2026-12-23:

- Accept the full `https://ror.org/<id>` URL only, with no bare ID and no checksum check. This is the same pattern as the agency app's Zod rule and `OrganisationValidator`, so the UI and the API cannot disagree.
- Check that the ROR exists on ror.org. The ticket's Background did not propose this, to avoid a network dependency on writes. Rob added it after the mint-time lookup above was found. The cost is that service point create and update return 503 while ror.org is unavailable; only operators make these edits, and they are rare.

## Tests

- Unit: `ServicePointValidatorTest` and `ServicePointServiceTest`.
- Integration: `ServicePointIntegrationTest` covers the 4 invalid create values from the ticket and a well-formed ROR that doesn't exist (`https://ror.org/000000000`, a 404 from the mockserver). It also checks that an update with either a malformed or a nonexistent owner leaves the stored owner unchanged. The existing update tests show that a ROR which exists still saves.
- The 503 path has unit-test coverage only, as for the organisation check: the mockserver has no ROR server-error expectation.
- Two scenarios have unit-test coverage only. A valid ROR create can't run as an intTest because there is no DataCite repository stub. A stored non-ROR owner can't be read back in an intTest because the suite is black-box and all seeded owners are valid RORs.

## Remaining

- The NFR's one-time check of existing service points has no task of its own. Production was checked for format on 2026-10-19 (all 26 hold a well-formed ROR URL, per the ticket's Background). Existence needs no separate check: DataCite publishing looks up the owner on ror.org on every RAiD write, so a service point in use already has a ROR that exists. Demo has not been checked.
- Nobody has checked whether other agencies' service points all hold a ROR that exists. A record that doesn't stays readable but can't be edited until its owner is corrected.
- In local dev and CI, ROR lookups go to the mockserver, which knows only `038sjwq14` and `039se3q37`. Editing a seeded service point with any other owner (for example UQ's `00rqy9422`) returns 400 locally.
- Changelog and release note (docs and process owner).
