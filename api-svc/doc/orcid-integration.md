# ORCID Integration

Each registration agency that writes RAiDs to contributors' ORCID records runs its
own [ORCID updater](../../orcid-updater/README.md). raid.org no longer runs a
shared ORCID integration, and the API does not call one.

The API's part is small:

- After a RAiD is minted or saved, the API posts its handle to the agency's
  updater (`POST {raid.orcid-integration.host}/raid-changes`, with the
  `X-Api-Key` header). The call runs in the background once the save commits. A
  failure is logged and the save still succeeds.
- Contributor statuses live in the API's database. Only the updater changes
  them, through `PUT /contributor/status`.

With `raid.orcid-integration.enabled` set to `false`, the default, the API makes
no call to an updater.

For more detail, see:

- [How the RAiD app, API, ORCID updater and ORCID communicate](../../doc/architecture/orcid-updater-communication.md)
- [ORCID integration settings](../../doc/reference/deployment-configuration.md#orcid-integration)
- [ADR: a per-RA ORCID updater](../../doc/adr/2026-10-23_per-ra-orcid-updater.md)
