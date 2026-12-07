### Each registration agency runs its own ORCID updater, built as a Java module in raid-au

* Status: proposed
* Who: proposed by RL
* When: 2026-10-23
* Related: RAID-974 (epic), RAID-975 (the updater), RAID-976 (RAiD API
  integration), RAID-977 (app), RAID-978 (cutover), RAID-1000 (this ADR and
  the API contract), RAID-887 (central updater has no caller authentication),
  RAID-904 (retries with no stop condition)


# Context

Today a single central ORCID updater, run by ARDC on AWS (Lambda and
DynamoDB, in raid-aws-private), writes RAiDs to researchers' ORCID records
for every registration agency (RA). It stores researchers' access tokens
unencrypted, writes them to its logs, does not authenticate its callers
(RAID-887), and keeps its own record of who has authenticated, separate from
the RAiD API. RAID-974 replaces it with an updater that each RA runs itself,
so that an RA writes to ORCID records only with its own client and only with
the researcher's consent.

The decisions below were recorded on RAID-974 and RAID-975 on 2026-10-20 and
2026-10-23. This ADR collects them in one place, with the API contract in
[orcid-updater-openapi-3.1.yaml](../../orcid-updater/idl/orcid-updater-openapi-3.1.yaml).


# Decision

## No dependency on AWS

The updater, its database and its email sending must not need AWS. Many RAs
run on premises. Each RA provides a PostgreSQL database and an SMTP server;
ARDC ships the updater as a container image whose Flyway migrations run on
startup, as the RAiD API's already do. RAiD AU may host its copy on AWS.

## A Java/Spring Boot module in raid-au

The updater is a new Gradle module in this repository, alongside `api-svc`
and `iam`. It shares the toolchain, CI and container build, and RAs that run
the RAiD API already run this stack. Reusing the central updater's
TypeScript was rejected: it is built around Lambda and DynamoDB, and its
token handling is what this work replaces.

## Its own database and login

The updater's PostgreSQL database and login are separate from the RAiD
API's. The API's login cannot read researcher tokens, the updater's login
cannot read RAiD data, and each can be upgraded or rolled back on its own.

## Status is per person, and the updater drives it

A contributor's status belongs to the person (ORCID iD), not to each RAiD.
The RAiD API already stores it that way, on the shared `contributor` row.
When the updater changes a status it calls a new RAiD API endpoint,
`PUT /contributor/status`, once per person. The existing
`PATCH /raid/{prefix}/{suffix}` was rejected for this: it replaces the whole
contributor list, creates a RAiD version, updates DataCite, notifies the
updater again (a loop), and overwrites the status it is sent.

Statuses keep the RAiD API's existing values so Member API integrators see
no breaking change: AUTHENTICATED, AWAITING_AUTHENTICATION,
AUTHENTICATION_REVOKED and UNAUTHENTICATED. AUTHENTICATION_FAILED is no
longer used.

Amended 2026-12-08 (RAID-1107): one value is added, MISMATCHED_ID. A
researcher who signs in with a different iD from the one the minter typed is
held until the minter acts, unless the invited email address is a verified
address on the signed-in ORCID record. While held, the RAiD shows
MISMATCHED_ID and only a minter who can edit the RAiD can see the signed-in
iD. Integrators that reject unknown enum values must accept the new one.

## The updater is the only ORCID writer

After every mint, update and patch, the RAiD API sends the updater the RAiD
handle. The updater reads the RAiD from the API with its own Keycloak client
(holding the existing `contributor-writer` role), writes entries for
authenticated contributors, holds back embargoed RAiDs until the embargo
ends, and deletes entries for contributors no longer on the RAiD. One
notification covers all of these, so the API needs no separate "contributor
removed" call. A failure in the updater never fails a RAiD save.

## The email never reaches the RAiD API

The app saves the RAiD first, then sends the handle, the contributor's iD
and the email straight to the updater. The updater checks the minter can
edit the RAiD by calling the API's permissions endpoint with the minter's
token, reads the title and service point name from the API, sends the
invitation and keeps only a keyed hash (HMAC-SHA-256), and only when the
researcher ticks "Remember me". The API's leftover contributor `email` field
is removed in RAID-976.

## Callers and credentials

| Caller | Endpoints | Credential |
|---|---|---|
| RAiD app | register invitation | Minter's Keycloak access token |
| RAiD API | RAiD changed, status | Shared API key (`X-Api-Key`) |
| RA administrator | data deletion, put code import | Keycloak token with `orcid-updater-admin` |
| Researcher, through the app | get invitation, start and complete authentication | Invitation token and OAuth state only |
| RA's Keycloak | the updater's public signing key (JWKS) | None |

The API uses an API key rather than a Keycloak service account so the API
needs no token handling for one internal call; both sides read it from
configuration.

In the other direction the updater calls the RAiD API with its own Keycloak
client, `orcid-updater`, and authenticates with `private_key_jwt`
(RFC 7523) instead of a client secret (decided 2026-10-27, RAID-1005 and
RAID-1011; client credentials must be created without manual steps). The
updater creates an RSA key pair on first start, keeps the private half in
its database encrypted with the token encryption key, and publishes the
public half at `/.well-known/jwks.json`. RAID-1011 creates the Keycloak
client at boot pointing at that URL, so no secret is ever generated, copied
or stored in two places. A secret created by Keycloak would have had to
reach the updater somehow, which is a manual step or a shared store that
agencies off AWS don't have. The cost is that Keycloak must be able to reach
the updater. If the token encryption key changes, the updater makes a new
key pair and Keycloak picks it up from the JWKS URL.

The RA turns the client on by setting `RAID_ORCID_UPDATER_JWKS_URL` in
Keycloak's environment (RAID-1011). A boot hook in the IAM SPI jar, on the
same `PostMigrationEvent` as the RAID-884 role backfill, then creates the
client, or puts it right if it has drifted, in every realm that holds
`service-point-user`, and grants its service account `contributor-writer`,
creating that role if the realm lacks it. It runs on every boot and leaves
the client's enabled flag alone, so an operator can still switch it off.
Unset, it does nothing, since the updater is optional for an RA.

## Researcher pages belong to the app; the updater is API only

Decided 2026-10-26 (RAID-1003). The landing, invalid-link, decline and
confirmation pages are React pages in the RAiD app, built under RAID-977.
The updater serves no pages: it provides JSON endpoints the app calls.

* Invitation links point into the app, at
  `<ORCID_UPDATER_APP_BASE_URL>/invitations/{token}`. The app reads what to
  show from `GET /invitations/{token}`.
* "Authenticate with ORCID" calls `POST /invitations/{token}/authentications`,
  which returns ORCID's authorisation URL for the app to send the browser to.
* ORCID's redirect URI is the app's `<ORCID_UPDATER_APP_BASE_URL>/orcid/callback`
  page, which passes ORCID's `state` and `code` or `error` to
  `POST /authentications`. The updater still holds the ORCID client secret
  and does the code exchange.
* Only the app's origin may call the updater from a browser (CORS, without
  credentials).
* Because the link token is in the app page's URL, the app's pages must send
  `Referrer-Policy: no-referrer`, so the token never reaches ORCID.

An earlier draft had the updater serve the pages itself, so that the
researcher flow would not depend on the app. It was rejected (RL,
2026-10-26): the researcher interface is the app's, built in React under
RAID-977, and is outside the updater's scope.

## What each ORCID entry says

Decided 2026-10-27 (RAID-1004). Each authenticated contributor gets one
membership entry per RAiD, sent as ORCID JSON (`application/vnd.orcid+json`).
The fields follow the central updater (raid-aws-private
`handler/orcid-writer`) so RAiD AU's existing entries keep their shape:

* department-name: the current primary title, else any current title.
* role-title: the label of the contributor's position with the latest start
  date, with that position's start and end dates.
* organization: the organisation that owns the RAiD (`identifier.owner.id`),
  looked up in ROR.
* url and an external id of type `raid`, relationship `self`: the RAiD URL.

**Every entry names the RAiD owner's organisation, because ORCID requires
one.** The RAiD schema has no affiliation for a contributor, so for a
contributor from another organisation the entry names an organisation they
may not belong to. We first decided to name it only on a principal
investigator's entry and leave it off the others. The ORCID sandbox
rejected a membership without an organisation
(`400 Bad request: organization must be present and valid`, 2026-10-27),
even though ORCID's affiliations tutorial says it is optional when an
external id is given. Naming the owner organisation on every entry is what
the central updater already does (RL, 2026-10-27).

If ROR can't find the owner organisation, the write is recorded as failed
without calling ORCID, and the next save of the RAiD tries again.

Revisit if the RAiD schema gains a contributor affiliation, or if ORCID
offers a section that fits a RAiD without an organisation.

How writes behave:

* The put code ORCID returns is kept per researcher and RAiD
  (`orcid_entry`), so later saves update the same entry.
* If ORCID says the stored put code no longer exists, the entry is created
  again, as RAID-975 requires. This also restores an entry the researcher
  deleted at ORCID while they are still on the RAiD; revoking access is how
  a researcher stops the updater writing.
* Entries of contributors removed from the RAiD are deleted at ORCID. If the
  researcher is no longer authenticated, the row is kept with a failure
  recorded, since the entry can't be deleted without their token.
* A 401 from ORCID means the researcher revoked access: they are marked
  revoked, nothing more is written for them, and their email fingerprint no
  longer matches new invitations, until they authenticate again.
* 5xx, 429 and no response are retried with back-off (3 attempts from 2
  seconds by default). Other errors are recorded straight away. The last
  failure is kept on the `orcid_entry` row with ORCID's message, never a
  token.
* Each researcher's write holds that iD's advisory lock, so two saves of
  the same RAiD can't both create an entry.

## Background work and status propagation

Decided 2026-10-27 (RAID-1005).

* **Embargo:** a RAiD that isn't open access is held back. Nothing is
  written and nothing is scheduled. It is written when the RAiD API saves it
  as open, which RAiD AU's access handler does when the embargo ends, and
  that save notifies the updater like any other. The updater has no timer of
  its own for embargoes.
* **Work queue:** "RAiD changed" notifications and status changes are queued
  in the `work_item` table and answered at once (202). Every instance polls
  the table, taking items with `FOR UPDATE SKIP LOCKED` and a claim timeout,
  so instances can be added or restarted without losing work. Requests for
  the same RAiD or iD are merged. A database table was chosen over a message
  broker because RAs already provide PostgreSQL and nothing else.
* **Status propagation:** the updater sets statuses in the RAiD API when an
  invitation is sent (AWAITING_AUTHENTICATION), a researcher signs in
  (AUTHENTICATED), ORCID rejects a token (AUTHENTICATION_REVOKED) and an
  invitation expires unused (UNAUTHENTICATED, found by a sweep on each
  poll). The worker works the status out from what the updater holds rather
  than sending the event's value, so a late or repeated item never
  downgrades someone: a stored token wins, then a pending invitation, then
  a revocation. On sign-in, every RAiD that names the researcher is queued
  for writing.
* **Retries:** when the RAiD API or Keycloak can't be reached, an item is
  tried again with back-off (5 attempts from 30 seconds by default), then
  kept with `failed_at` for operators until it is requested again. This is
  about reaching the RAiD API. ORCID writes are still not retried in the
  background (see "How writes behave"): a failed write is recorded on its
  entry and the next save tries again.
* **Typed iD differs from the signed-in iD:** the updater replaces the
  typed iD with the signed-in one on the invitation's RAiD (see "Open
  questions"), then pushes the signed-in iD's status and syncs the RAiD to
  ORCID. `GET /contributors/status` for the typed iD still returns
  AUTHENTICATED with `authenticatedId` set to the signed-in iD. The updater
  never marks the typed iD itself as authenticated.

## Other defaults

* Invitations expire after 14 days (configurable) and fall back to
  UNAUTHENTICATED. At most one invitation per researcher while a link is
  valid.
* Failed ORCID writes are retried with back-off up to a configured limit,
  then recorded for operators. There are no background retries of ORCID
  writes; the next status change or save tries again. Calls to the RAiD API
  are retried in the background (see above).
* A deletion request removes the entries the updater wrote, revokes the
  token at ORCID, then deletes the hash, consent time, token and put codes.
  ORCID revokes a token with `POST /oauth/revoke` (client credentials and
  the token, form encoded); revoking either the access or refresh token
  revokes both. If ORCID fails, nothing is deleted locally, so the request
  can be repeated. If the researcher already revoked access at ORCID, the
  entries can't be removed and the response says how many are left
  (RAID-1006).
* RAiD AU keeps its existing ORCID client, so put codes from the central
  updater are imported (from a CSV file, so the updater needs no AWS access)
  and existing entries are updated, not duplicated. Other RAs start empty.
  The file holds handle, iD and put code; an entry that already has a put
  code is kept, so the import can be repeated (RAID-1007). Exporting the
  file from the central updater's `ContributorRaid` table, where the put
  code is the last segment of `location`, is a RAID-978 step.


# Consequences

* RAID-976 adds `PUT /contributor/status`, the "RAiD changed" notification,
  the API key configuration, and removes the contributor `email` field. It
  also adds an `ETag` to reading a RAiD and an optional `If-Match` to
  `PATCH /raid/{prefix}/{suffix}`.
* Each RA must provide PostgreSQL, SMTP, an ORCID member client and two
  Keycloak clients or roles. RAID-886 documents the settings.
* The updater depends on the RAiD API being reachable to send invitations
  and to write; the API does not depend on the updater to save.
* The RA's Keycloak must be able to reach the updater's JWKS URL, and the
  RA sets that URL as `RAID_ORCID_UPDATER_JWKS_URL` for Keycloak. RAID-1011
  creates the updater's client from it at boot.


# Open questions

* Resolved 2026-11-30 (RAID-976, RAID-1084): when a researcher
  authenticates as a different iD from the one the minter typed, the
  updater replaces the typed iD on the invitation's RAiD only. It reads the
  RAiD, changes that one entry and sends the list back with the existing
  `PATCH /raid/{prefix}/{suffix}`, with `If-Match` set to the `ETag` it
  read. If the RAiD has been saved since, the API returns 412 and the
  updater reads it again. Unlike a status change, this is a change to the
  contributor list, so the new version, the DataCite update and the
  notification back to the updater are all wanted: the notification is what
  writes the membership to the researcher's ORCID record.
  * A dedicated `PUT /raid/{prefix}/{suffix}/contributor/orcid {from, to}`
    was considered and dropped. It named an action rather than a resource,
    and duplicated what PATCH already does for callers with the
    `contributor-writer` role. What PATCH lacked was a version check, so a
    client that read an older version could overwrite a newer one or put a
    replaced iD back. The `ETag` and `If-Match` close that gap for every
    client.
  * If the returned iD is already on the RAiD, the change fails like any
    other duplicate contributor (400). The two entries are not merged: a
    forwarded invitation would otherwise combine two different people.
    PATCH now rejects duplicates, as PUT always did.
  * Other RAiDs naming the typed iD are not touched. The typed iD may belong
    to someone else, and a minter must not be able to change RAiDs they
    can't edit by inviting an iD with their own email address.
  * The replacement is background work (RAID-1085), queued in the same
    transaction that records the sign-in and keyed by the invitation, so the
    log names the invitation and RAiD but never an iD. A 412 is retried
    straight away up to three times; after that, or when the API can't be
    reached, the work item backs off like any other. A 400 is not retried:
    it is logged as a warning with the RAiD handle and counted in the
    `orcid.updater.id.replacements` metric (tag `outcome`). Whatever the
    outcome, the signed-in iD's status is then pushed and the RAiD synced,
    since after a rejection the RAiD already names that iD. The status
    waits for the replacement because the RAiD API has no contributor with
    the signed-in iD until a RAiD names it.
* Resolved 2026-10-26 (RAID-1003): the updater requests
  `/read-limited /activities/update`. ORCID's affiliations tutorial says
  editing memberships needs `/activities/update` and that `/read-limited`
  should be requested for reading them
  (https://github.com/ORCID/ORCID-Source/blob/main/orcid-api-web/tutorial/affiliations.md).
* ORCID documents token revocation as `POST /oauth/revoke` with the client
  ID, client secret and token
  (https://info.orcid.org/ufaqs/how-can-i-revoke-tokens/). RAID-1006 still
  has to confirm it against the sandbox.
* How the app's confirmation page tells researchers to revoke access at
  ORCID is for RAID-977. ORCID's help centre refuses automated requests, so
  the button wording was not verified here.
