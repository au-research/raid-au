# RAID-984: Reject a service point owner that is not a ROR

- Story: [RAID-984](https://ardc.atlassian.net/browse/RAID-984) (no sub-tasks)
- Pull request: [#860](https://github.com/au-research/raid-au/pull/860)

## What changed

`POST /service-point/` and `PUT /service-point/{id}` now return 400 unless `identifierOwner` is a full ROR URL (`https://ror.org/` followed by 9 lower-case letters or digits).

- `ServicePointValidator` (new) holds the rule. It throws `ValidationException`, which the global `RaidExceptionHandler` returns as a standard `ValidationFailureResponse` with `fieldId: identifierOwner`.
- `ServicePointService.create` and `update` call the validator first. On create, this happens before the DataCite repository is made, so a rejected request leaves nothing behind.
- Reads are unchanged.

## Why

The service point owner is public. It drives attribution in the Federation API and the Zenodo dump, but before this change only the agency app form checked it.

## Decision

Rob decided on 2026-12-23 to accept the full `https://ror.org/<id>` URL only, with no bare ID and no checksum check. This is the same pattern as the agency app's Zod rule and `OrganisationValidator`, so the UI and the API cannot disagree. There is no existence check against ror.org, so writes don't depend on the network.

## Tests

- Unit: `ServicePointValidatorTest` and `ServicePointServiceTest`.
- Integration: `ServicePointIntegrationTest` covers the 4 invalid create values from the ticket and an invalid update that leaves the stored owner unchanged.
- Two scenarios have unit-test coverage only. A valid ROR create can't run as an intTest because there is no DataCite repository stub. A stored non-ROR owner can't be read back in an intTest because the suite is black-box and all seeded owners are valid RORs.

## Remaining

- The NFR's one-time check of existing production and demo service points against the validator.
- Nobody has checked whether other agencies' service points all hold a ROR. A record that doesn't stays readable but can't be edited until its owner is corrected.
- Changelog and release note (docs and process owner).
