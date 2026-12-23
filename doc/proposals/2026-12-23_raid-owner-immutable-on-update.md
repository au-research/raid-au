# Proposal: a RAiD update must not change the RAiD's owner

- Status: draft ticket, awaiting approval before it is created in JIRA
- Found while working on: [RAID-984](https://ardc.atlassian.net/browse/RAID-984) (service point owner must be a ROR), PR [#860](https://github.com/au-research/raid-au/pull/860)
- Date: 2026-12-23

## 1. Finding

`PUT /raid/{prefix}/{suffix}` takes `identifier.owner.id` from the request body and saves it. Nothing compares it with the stored owner or the service point's owner. A client that can edit a RAiD can therefore change the RAiD's public owner.

On create this cannot happen: `IdFactory` always sets the owner from the service point record. RAID-984 makes sure that value is a ROR that exists.

### Evidence from the code

- `RaidService.update` reads the owner from the request and passes the request to `raidHistoryService.save`, `dataciteSvc.update` and `raidIngestService.update` without changing it.
- `ValidationService.validateForUpdate` checks that the identifier's handle matches the path. It does not check the owner.
- The only owner check on update is bean validation from `raid-openapi-3.1.yaml`: `Owner.id` has `pattern: "^https:\/\/ror[.]org/.*$"`. Any value under `https://ror.org/` passes.
- The update checksum (`RaidChecksumService`) covers the whole request, identifier included. An owner-only change counts as a change and creates a new version.
- DataCite publishing looks up the owner's name on ror.org (`DatacitePublisherFactory`) and sends it as the DOI's `publisher`.

### Evidence from a local probe

A throwaway integration test was run against the dev profile on 2026-12-23. It minted a RAiD (owner `https://ror.org/038sjwq14`, service point 20000000), then sent an update that changed only `identifier.owner.id`. The probe was not committed.

| Update changes | Response | Stored afterwards |
|---|---|---|
| title only (control) | 200 | version 2, owner unchanged |
| owner to another real ROR (`https://ror.org/039se3q37`) | **200** | **version 2, owner is `https://ror.org/039se3q37`** |
| owner to a well-formed ROR that does not exist (`https://ror.org/000000000`) | **502** "Upstream service unavailable" | version 1, unchanged |
| owner to `not-a-ror` | 400, `identifier.owner.id` `invalidValue` | version 1, unchanged |

Two problems:

1. **Owner reassignment (row 2).** The RAiD, its history and its DataCite publisher now name a different organisation. RAID-984's goal is that "the public owner field can be trusted by every consumer"; this path undermines it.
2. **Misleading error (row 3).** A client mistake is reported as an upstream outage (502), which tells the caller to retry rather than fix the request. Nothing is saved, so the data is safe.

### Not verified

- Whether any production client has ever sent a changed owner. This needs a query of `raid_history` for RAiDs whose owner differs between versions. Not run.
- What happens in demo, stage and prod, which use the real ror.org rather than the dev mockserver. The code path is the same.
- `identifier.owner.servicePoint` is also taken from the body. For non-operators, `RaidService.update` rejects a value that differs from the caller's service point. An operator's update was not probed.

## 2. Options

| Option | Behaviour on update | Effect on clients |
|---|---|---|
| **A. Reject a changed owner (recommended)** | 400 on `identifier.owner.id` if it differs from the stored version being edited | Clients that send back what they read are unaffected. A client that changes the owner gets a clear error. |
| B. Ignore the body value | Keep the stored owner whatever the body says | No new errors, but a client's change is silently dropped and the response differs from the request |
| C. Validate the new owner | Check format and existence like RAID-984 | Still allows reassignment to any real organisation, so it doesn't fix problem 1 |

Option A fixes both problems: row 2 and row 3 both become a 400, and no ror.org call is made for a changed owner.

## 3. Open questions for the ticket owner

1. Is there ever a legitimate reason to change a RAiD's owner, for example by an operator after an organisation merger? If so, it should be a separate operator-only action, not a side effect of an ordinary update.
2. When a service point's owner changes (allowed since RAID-984 if the new value is a ROR that exists), should existing RAiDs keep their old owner? Option A keeps it. This proposal does not change that.

## 4. Draft ticket

**Type:** Bug
**Summary:** A RAiD update can change the RAiD's owner

**Description:**

Summary
A RAiD update takes identifier.owner.id from the request body and saves it, so any client that can edit a RAiD can change its public owner. The owner drives attribution in DataCite (publisher), the Federation API and the Zenodo dump. This story makes the API reject an update that changes the owner.

Background
Confirmed from source (2026-12-23): RaidService.update saves identifier.owner.id from the request. ValidationService.validateForUpdate does not check it. The only check is the 3.1 spec pattern ^https://ror[.]org/.*$.
Confirmed by local probe (2026-12-23, dev profile, see the linked proposal): changing only the owner to another real ROR returned 200 and saved version 2 with the new owner. Changing it to a well-formed ROR that does not exist returned 502 "Upstream service unavailable" and saved nothing.
Create is not affected: IdFactory sets the owner from the service point, which RAID-984 validates.
Not yet verified: whether any stored RAiD has had its owner changed by an update. Check raid_history before release.
Not yet decided: whether operators need a separate way to change a RAiD's owner.

Acceptance criteria
```gherkin
Feature: A RAiD update cannot change the RAiD's owner

  Scenario: an update that keeps the owner succeeds
    Given an existing RAiD
    When the user updates its title and sends back the stored identifier.owner.id
    Then the response status is 200

  Scenario Outline: an update that changes the owner is rejected
    Given an existing RAiD whose owner is "https://ror.org/038sjwq14"
    When the user updates it with identifier.owner.id "<value>"
    Then the response status is 400
    And the failure is on field "identifier.owner.id"
    And the stored RAiD is unchanged

    Examples:
      | value                     |
      | https://ror.org/039se3q37 |
      | https://ror.org/000000000 |

  Scenario: a rejected owner change makes no ror.org or DataCite call
    Given an existing RAiD
    When the user updates it with a different identifier.owner.id
    Then the API does not look up the new owner on ror.org
    And the API does not send an update to DataCite
```

Non-functional requirements
Robust testing: an automated regression-guard suite in the existing integration tests covers the scenarios above.
No manual migrations: this applies and is complied with. The change affects new writes only. RAiDs whose owner was already changed are found by the one-off raid_history check and handled separately if any exist.

Tasks
[ ] Dev: in update validation, compare identifier.owner.id with the stored version being edited and reject a difference with 400.
[ ] Dev: integration tests for the scenarios above.
[ ] Dev: one-off check of raid_history in demo, stage and prod for RAiDs whose owner differs between versions.
[ ] Decision: whether operators need a separate owner-change action (Matthias).
[ ] Action item (docs and process owner): changelog and release note.
