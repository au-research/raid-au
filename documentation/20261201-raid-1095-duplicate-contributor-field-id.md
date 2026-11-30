# RAID-1095: name the duplicated contributor in a duplicate failure

- Story: [RAID-976](https://ardc.atlassian.net/browse/RAID-976)
- Sub-task: [RAID-1095](https://ardc.atlassian.net/browse/RAID-1095)
- PR: [#813](https://github.com/au-research/raid-au/pull/813)

## Why

`ContributorValidator.validateNoDuplicates` reported every duplicate
contributor with `fieldId` set to `contributor[1].id`, whichever contributors
were actually duplicated. Since RAID-1084, create, update and patch share this
check. A client that highlights the field named in a failure therefore marked
the wrong contributor.

## What changed

- **Position:** each repeat of an iD is now reported at its own position. The
  first occurrence is kept, and every later one gets a failure naming it, for
  example `contributor[3].id`.
- **Number of failures:** there is one failure per extra occurrence, in list
  order. Before, there was one failure per duplicated iD. An iD listed three
  times now gives two failures.
- **Unchanged:** the error type (`duplicateValue`) and the message wording,
  including the total number of occurrences.

The existing tests put their duplicates at positions 0 and 1, which is why the
hard-coded value never failed them. Their expectations are unchanged.

## Tests

- Unit tests: 1142 run, 0 failures, 18 skipped (existing). New:
  `ContributorValidatorTest$DuplicatePosition` covers positions 0 and 3 on
  create/update and patch, two different iDs each duplicated, and an iD listed
  three times.
- Mutation check: all three new tests fail when the hard-coded
  `contributor[1].id` is put back.
- Integration tests: 282 run, 0 failures, 16 skipped (existing), against this
  branch's API.
- Compiles with `--release 17`.
