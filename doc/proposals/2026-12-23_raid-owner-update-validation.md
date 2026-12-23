# Proposal: validate a RAiD's new owner on update

- Status: draft ticket, awaiting approval before it is created in JIRA
- Found while working on: [RAID-984](https://ardc.atlassian.net/browse/RAID-984) (service point owner must be a ROR), PR [#860](https://github.com/au-research/raid-au/pull/860)
- Date: 2026-12-23

## 1. Finding

A RAiD update can change `identifier.owner.id`, which moves the RAiD to another organisation. This is an intended feature (Rob, 2026-12-23).

The new owner is checked only by bean validation from `raid-openapi-3.1.yaml`: `Owner.id` has `pattern: "^https:\/\/ror[.]org/.*$"`. Any value under `https://ror.org/` passes, including a ROR that does not exist. DataCite publishing then looks up the owner's name on ror.org (`DatacitePublisherFactory`), that lookup fails, and the client gets a 502 that blames an upstream outage for its own mistake.

On create, the owner always comes from the service point (`IdFactory`), which RAID-984 checks for format and existence.

### Evidence from a local probe

A throwaway integration test was run against the dev profile on 2026-12-23. It minted a RAiD (owner `https://ror.org/038sjwq14`), then sent an update that changed only `identifier.owner.id`. The probe was not committed.

| New owner | Response | Stored afterwards |
|---|---|---|
| another real ROR (`https://ror.org/039se3q37`) | 200 | version 2 with the new owner (intended) |
| well-formed ROR that does not exist (`https://ror.org/000000000`) | **502** "Upstream service unavailable" | version 1, unchanged |
| `not-a-ror` | 400, `identifier.owner.id` `invalidValue` | version 1, unchanged |

The 502 tells the caller to retry rather than fix the request. Nothing is saved, so the data is safe.

The loose pattern also accepts malformed values such as `https://ror.org/abc` or `https://ror.org/038SJWQ14`. These were not probed. In demo, stage and prod they would fail the same way, with the ror.org lookup returning 404 and the client getting a 502.

### Not verified

- Demo, stage and prod use the real ror.org rather than the dev mockserver. The code path is the same, but the 502 has not been reproduced there.

## 2. Proposed behaviour

When an update changes the owner, check the new value with the same rule RAID-984 uses for the service point owner:

| New owner | Response |
|---|---|
| not `^https://ror\.org/[0-9a-z]{9}$` | 400, `identifier.owner.id` `invalidValue` |
| well-formed, but ror.org answers 404 | 400, `identifier.owner.id` `notFound` |
| ror.org unreachable, or answers anything other than 200 or 404 | 503, `ResolverUnavailable` |

An update that keeps the stored owner is not sent to ror.org, following the RAID-935 pattern for unchanged related objects. RAiDs whose stored owner predates the rule can still be edited.

The format and existence rule from RAID-984 (`ServicePointValidator`) can be shared rather than copied.

## 3. Draft ticket

**Type:** Bug
**Summary:** A RAiD update with an unknown owner ROR returns 502 instead of 400

**Description:**

Summary
A RAiD update can move the RAiD to another organisation by changing identifier.owner.id. That is intended. But the new owner is only checked against the loose pattern ^https://ror[.]org/.*$, so a ROR that does not exist gets through validation and fails later in the DataCite publisher lookup. The client gets 502 "Upstream service unavailable" for its own mistake. This story validates a changed owner the same way RAID-984 validates the service point owner.

Background
Confirmed from source (2026-12-23): the only check on identifier.owner.id on update is the 3.1 spec pattern. DatacitePublisherFactory looks up the owner's name on ror.org.
Confirmed by local probe (2026-12-23, dev profile, see the linked proposal): changing the owner to https://ror.org/000000000 returned 502 and saved nothing. Changing it to another real ROR returned 200, as intended.
Decision (Rob, 2026-12-23): moving a RAiD to another organisation by update is a feature. This story does not restrict it.
Create is not affected: the owner comes from the service point, which RAID-984 validates.

Acceptance criteria
```gherkin
Feature: A RAiD's new owner is validated on update

  Scenario: an update that moves the RAiD to another existing ROR succeeds
    Given an existing RAiD whose owner is "https://ror.org/038sjwq14"
    When the user updates it with identifier.owner.id "https://ror.org/039se3q37"
    Then the response status is 200
    And the stored owner is "https://ror.org/039se3q37"

  Scenario Outline: an update with an invalid new owner is rejected
    Given an existing RAiD
    When the user updates it with identifier.owner.id "<value>"
    Then the response status is 400
    And the failure is on field "identifier.owner.id" with errorType "<errorType>"
    And the stored RAiD is unchanged

    Examples:
      | value                     | errorType    |
      | https://ror.org/000000000 | notFound     |
      | https://ror.org/abc       | invalidValue |

  Scenario: an update that keeps the stored owner does not call ror.org
    Given an existing RAiD
    When the user updates its title and sends back the stored identifier.owner.id
    Then the response status is 200
    And the API does not look up the owner on ror.org during validation
```

Non-functional requirements
Robust testing: an automated regression-guard suite in the existing integration tests covers the scenarios above.
No manual migrations: this applies and is complied with. The change affects new writes only. A stored owner that predates the rule stays editable while it is unchanged.

Tasks
[ ] Dev: validate a changed identifier.owner.id on update with the RAID-984 format and existence rule, sharing ServicePointValidator's logic.
[ ] Dev: integration tests for the scenarios above.
[ ] Action item (docs and process owner): changelog and release note.
