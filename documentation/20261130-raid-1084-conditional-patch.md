# RAID-1084: Reject a stale or duplicate PATCH of a RAiD's contributors

- JIRA: [RAID-1084](https://ardc.atlassian.net/browse/RAID-1084), sub-task of
  [RAID-976](https://ardc.atlassian.net/browse/RAID-976). The updater side is
  [RAID-1085](https://ardc.atlassian.net/browse/RAID-1085), which must not be
  released before this.
- Branch: `feature/RAID-1084` into `feature/RAID-976`
- PR: [#811](https://github.com/au-research/raid-au/pull/811)

## What changed and why

When ORCID returns a different iD from the one the minter typed, the RAiD is
to be updated to the returned iD (Rob, 2026-11-26). The first design added
`PUT /raid/{prefix}/{suffix}/contributor/orcid {from, to}`. Rob rejected it on
2026-11-30 as an action endpoint, moving away from REST: the updater can
already change contributors with `PATCH /raid/{prefix}/{suffix}`. What PATCH
lacked was a version check. It overwrote the latest contributor list whatever
version the caller had read, so a change saved in between was lost, and a
stale PATCH could put a replaced iD back. PATCH also accepted a list naming
the same iD twice, which PUT rejects.

- **ETag**: `GET /raid/{prefix}/{suffix}` returns the RAiD's version as a
  strong entity tag, for example `"3"`.
- **If-Match**: PATCH accepts an optional `If-Match`. If the RAiD is no longer
  at that version, the API returns 412 Precondition Failed and nothing
  changes. `*` matches any version; weak tags (`W/"3"`) never match, as
  RFC 9110 requires for If-Match.
- **Concurrent saves**: two PATCHes from the same version both try to save
  the next version, and `raid_history`'s primary key lets only one insert it.
  With `If-Match` the loser gets 412. Without it, the existing 400 "stale
  version" is kept, so existing callers see no change.
- **Duplicates**: PATCH now rejects a contributor list naming the same iD
  twice with 400, using the same check as create and update.
- **CORS**: `If-Match` is an allowed request header and `ETag` is exposed, so
  the app can use them.
- PUT is unchanged.

The replacement itself (read, replace the entry, PATCH with `If-Match`,
retry on 412) is the updater's job in RAID-1085. If the returned iD is
already on the RAiD, the PATCH fails as a duplicate; the entries are not
merged (Rob, 2026-11-30). The earlier `{from, to}` work is kept on a local
branch only and was not pushed.

## Tests

- Unit: `IfMatchTest`; `RaidServiceTest.PatchContributorsIfMatch` (current
  version, `*`, stale, concurrent save with and without `If-Match`);
  `RaidControllerTest` (ETag on read, 404 without ETag, If-Match passed
  through, 412 response); `ContributorValidatorTest` (duplicates on patch).
- Integration: `ConditionalPatchIntegrationTest` covers the ETag, a PATCH at
  the current version, a stale PATCH, no `If-Match`, two concurrent PATCHes
  and a duplicate contributor. Existing PATCH intTests pass `null` for the
  new header.

## Docs

- API specs (template, 3.1, strict 3.1 and 3.0): `ETag`, `If-Match`, 412.
- `doc/adr/2026-10-23_per-ra-orcid-updater.md`: the open question about a
  different iD at sign-in is resolved, with why the `{from, to}` endpoint was
  dropped and why entries are not merged.
- `doc/architecture/orcid-updater-communication.md`: the conditional PATCH.

## Recommended future work

A changelog for each RAiD in the API, so minters can see changes the updater
made, or tried to make, in the background. Posted on RAID-976 for Matthias to
follow up.
