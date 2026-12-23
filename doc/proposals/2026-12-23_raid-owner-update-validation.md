# Proposal: reject a RAiD update that changes its owner or service point

- Status: draft ticket, awaiting approval before it is created in JIRA
- Found while working on: [RAID-984](https://ardc.atlassian.net/browse/RAID-984) (service point owner must be a ROR), PR [#860](https://github.com/au-research/raid-au/pull/860)
- Date: 2026-12-23

## 1. Finding

A RAiD's service point and owner are fixed when it is minted:

- `IdFactory` sets `identifier.owner.id` from the service point's `identifierOwner` and `identifier.owner.servicePoint` from the service point.
- The service point decides the DOI's DataCite repository and prefix, and who can edit the RAiD (`RaidAuthorizationService.servicePointOwner` checks the stored service point).
- A RAiD cannot be moved through the API, and it cannot be updated to reflect an out-of-band change to the underlying DataCite repository, such as a transfer in Fabrica (Rob, 2026-12-23). Earlier tickets reach the same conclusion: [RAID-139](https://ardc.atlassian.net/browse/RAID-139) (move a RAiD between service points) and [RAID-138](https://ardc.atlassian.net/browse/RAID-138) (move a RAiD to another RA). No procedure for a move is documented.

The update endpoint does not enforce this. `RaidService.update` takes both values from the request body:

- `identifier.owner.id` is checked only by bean validation from `raid-openapi-3.1.yaml` (`pattern: "^https:\/\/ror[.]org/.*$"`). Any value under `https://ror.org/` is saved, so the public owner can name an organisation that neither controls the RAiD nor holds its DOI.
- `identifier.owner.servicePoint` chooses which repository's credentials are sent to DataCite for `PUT /dois/{handle}`, and the new value is saved.

### Evidence from a local probe

A throwaway integration test was run against the dev profile on 2026-12-23. It minted a RAiD on service point 20000000 (owner `https://ror.org/038sjwq14`), then sent updates that changed only `identifier.owner.id`. The probe was not committed.

| New owner | Response | Stored afterwards |
|---|---|---|
| another real ROR (`https://ror.org/039se3q37`) | 200 | version 2 with the new owner, still on service point 20000000 |
| well-formed ROR that does not exist (`https://ror.org/000000000`) | 502 "Upstream service unavailable" (DataCite publisher name lookup on ror.org fails) | version 1, unchanged |
| `not-a-ror` | 400, `identifier.owner.id` `invalidValue` | version 1, unchanged |

The first row is the problem: the owner changed and nothing else did.

### Not verified

- Changing `identifier.owner.servicePoint` was not probed. When the new service point's repository does not hold the DOI, DataCite is expected to reject the `PUT`, which the API would return as a 502. When it does, the change would be saved.
- How many stored RAiDs already have an owner that differs from their service point's owner is unknown. A RAiD can drift through an update like the probe's, or when its service point's owner is changed later ([RAID-137](https://ardc.atlassian.net/browse/RAID-137)).

## 2. Proposed behaviour

On update, compare the request with the stored version being edited:

| Request | Response |
|---|---|
| `identifier.owner.servicePoint` differs from the stored value | 400, `identifier.owner.servicePoint` `invalidValue` |
| `identifier.owner.id` equals the stored owner | accepted |
| `identifier.owner.id` equals the service point's current `identifierOwner` | accepted |
| `identifier.owner.id` is anything else | 400, `identifier.owner.id` `invalidValue` |

- No call to ror.org is needed. The service point's owner was checked when the service point was saved (RAID-984).
- A RAiD that has already drifted stays editable: sending back its stored owner is accepted.
- Accepting the service point's current owner lets a drifted RAiD be brought back in line by an ordinary update.
- The rule applies to every caller, operators included.
- The checks run before anything is saved or sent to DataCite. The stored version is already read on update (`raidHistoryService.findByHandleAndVersion`), as the RAID-935 related-object checks do.

### Open decision

Whether to accept the service point's current owner (rows 2 and 3) or only the stored owner. Accepting both is recommended above.

## 3. Draft ticket

**Type:** Bug
**Summary:** A RAiD update can change its owner and service point, which the RAiD Service cannot honour

**Description:**

Summary
A RAiD's service point and owner are fixed when it is minted: the service point decides the DataCite repository, the prefix and who can edit it. But the update endpoint saves whatever identifier.owner.id and identifier.owner.servicePoint the client sends. An update can relabel the public owner as another organisation while nothing else changes. This story rejects an update that changes either value.

Background
Decision (Rob, 2026-12-23): a RAiD cannot be moved through the API, and cannot be updated to reflect an out-of-band change to its DataCite repository. See also RAID-139 and RAID-138.
Confirmed from source (2026-12-23): RaidService.update takes the owner and service point from the request body. The owner is only checked against the 3.1 spec pattern ^https://ror[.]org/.*$. The service point chooses which repository's credentials are sent to DataCite.
Confirmed by local probe (2026-12-23, dev profile, see the linked proposal): changing only the owner to another real ROR returned 200 and saved it, with the service point unchanged. Changing it to a ROR that does not exist returned 502 and saved nothing.
Not verified: changing the service point; how many stored RAiDs already have an owner that differs from their service point's owner.

Acceptance criteria
```gherkin
Feature: A RAiD's owner and service point cannot be changed by update

  Background:
    Given service point 20000000 whose owner is "https://ror.org/038sjwq14"
    And an existing RAiD on service point 20000000 whose owner is "https://ror.org/038sjwq14"

  Scenario: an update that keeps the owner and service point succeeds
    When the user updates the RAiD's title
    Then the response status is 200
    And the stored owner is "https://ror.org/038sjwq14"

  Scenario Outline: an update that changes the owner is rejected
    When the user updates the RAiD with identifier.owner.id "<value>"
    Then the response status is 400
    And the failure is on field "identifier.owner.id" with errorType "invalidValue"
    And the stored RAiD is unchanged
    And nothing is sent to DataCite

    Examples:
      | value                     |
      | https://ror.org/039se3q37 |
      | https://ror.org/000000000 |

  Scenario: an update that changes the service point is rejected
    Given service point 20000001
    When the user updates the RAiD with identifier.owner.servicePoint 20000001
    Then the response status is 400
    And the failure is on field "identifier.owner.servicePoint" with errorType "invalidValue"
    And the stored RAiD is unchanged
    And nothing is sent to DataCite

  Scenario: a RAiD whose owner differs from its service point's owner stays editable
    Given an existing RAiD on service point 20000000 whose stored owner is "https://ror.org/039se3q37"
    When the user updates the RAiD's title and sends back the stored owner
    Then the response status is 200

  Scenario: a drifted RAiD can be brought back to its service point's owner
    Given an existing RAiD on service point 20000000 whose stored owner is "https://ror.org/039se3q37"
    When the user updates the RAiD with identifier.owner.id "https://ror.org/038sjwq14"
    Then the response status is 200
    And the stored owner is "https://ror.org/038sjwq14"
```

Non-functional requirements
Robust testing: an automated regression-guard suite in the existing integration tests covers the scenarios above.
No manual migrations: this applies and is complied with. Stored RAiDs are not changed. One read-only query per environment is listed under Tasks.

Tasks
[ ] Dev: on update, reject a changed identifier.owner.servicePoint, and an identifier.owner.id that is neither the stored owner nor the service point's current owner, before saving or calling DataCite.
[ ] Dev: unit and integration tests for the scenarios above.
[ ] Dev: read-only query in demo, stage and prod for RAiDs whose owner differs from their service point's owner; report the counts on this ticket.
[ ] Action item (docs and process owner): changelog and release note.

## 4. Related, not in scope

These are noted for separate tickets, if wanted:

- RAID-139 is Done, but no procedure exists for moving a RAiD, and the RAiD Service cannot reflect a Fabrica transfer. Its outcome could be recorded as "not supported".
- When a service point's owner changes (RAID-137), RAiDs already minted there keep the old owner.
