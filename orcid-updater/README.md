# ORCID updater

A service each registration agency runs to authenticate researchers' ORCID
iDs and write RAiDs to their ORCID records with their consent (RAID-975).

* API contract: [idl/orcid-updater-openapi-3.1.yaml](idl/orcid-updater-openapi-3.1.yaml)
* Design decisions: [ADR 2026-10-23](../doc/adr/2026-10-23_per-ra-orcid-updater.md)
* How the app, API, updater and ORCID communicate:
  [diagrams](../doc/architecture/orcid-updater-communication.md)

## What an RA provides

* A PostgreSQL database and login for the updater only. Never give the RAiD
  API's login access to it: it holds researchers' ORCID tokens. Migrations
  run automatically on startup into the `orcid_updater` schema.
* An SMTP server, with a sender address on the RA's own domain.
* An ORCID member API client, with the RAiD app's callback page registered
  as a redirect URI: `<ORCID_UPDATER_APP_BASE_URL>/orcid/callback`. ORCID
  rejects sign-in if it is missing. The updater asks for the
  `/read-limited /activities/update` scopes.
* The RAiD app (RAID-977), which shows researchers their pages and calls the
  updater. The updater serves no pages of its own.
* The RA's Keycloak realm, which issues minter and administrator tokens,
  and the updater's own token. The updater signs in to Keycloak as the
  client `orcid-updater`, which needs the RAiD API's `contributor-writer`
  role. It authenticates with a key it creates itself, not a secret:
  Keycloak reads the public half from
  `<updater URL>/.well-known/jwks.json`, so Keycloak must be able to reach
  the updater. Set that URL as `RAID_ORCID_UPDATER_JWKS_URL` in Keycloak's
  environment and Keycloak creates the client, with the role, on its next
  start (RAID-1011). See
  [Keycloak configuration](../iam/doc/keycloak-configuration.md#orcid-updater-confidential-signed-jwt-created-at-boot).
* Outbound HTTPS to the ORCID API and to the ROR API (`api.ror.org`).

Nothing needs AWS.

## Background work

The RAiD API tells the updater about every saved RAiD (`POST /raid-changes`),
and the updater answers straight away. The work itself is queued in the
`work_item` table and done in the background, by every running instance:

* RAiD changed: read the RAiD from the RAiD API and bring its ORCID entries
  in step. An embargoed RAiD is held back; it is written when the embargo
  ends and the RAiD is saved as open.
* An invitation was registered: send its email once the RAiD's landing page
  is live, so the title can link to it. The page is checked every
  `ORCID_UPDATER_INVITATION_LANDING_PAGE_CHECK_INTERVAL` until it is live or
  `ORCID_UPDATER_INVITATION_LANDING_PAGE_WAIT_LIMIT` has passed; then the
  email is sent with the title as plain text. An embargoed RAiD's email is
  sent at once, because its landing page does not show the title. Until the
  email is sent, the address is stored encrypted; it is deleted when the
  email is sent or the invitation expires. The link's expiry starts when the
  email is sent.

  If the mail server rejects the address, the invitation fails at once and
  the contributor's status becomes `AUTHENTICATION_FAILED`, so the minter
  can correct the address. If the mail server can't be reached, refuses the
  updater's credentials or fails temporarily, the email is tried again every
  `ORCID_UPDATER_INVITATION_SEND_RETRY_INTERVAL` until the invitation
  expires; if it expires unsent, the status becomes `AUTHENTICATION_FAILED`.
  If the mail server accepts the email but it bounces later, the updater
  only learns of it when it reads the bounce mailbox (see
  [Bounces](#bounces)).
* A researcher's status changed (invitation registered or expired, signed in, token
  rejected by ORCID): set it in the RAiD API with `PUT /contributor/status`.
  On sign-in, every RAiD that names the researcher is written to ORCID.

When the RAiD API or Keycloak can't be reached, the item is tried again,
waiting longer each time. After the last attempt it stays in `work_item`
with `failed_at` and `failure` set, for operators, until the same RAiD or
researcher is queued again. The `orcid.updater.work.failed` and
`orcid.updater.work.overdue` gauges show these and a stopped worker (see
[Metrics](#metrics)).

## What it writes to ORCID

Each authenticated contributor gets one membership entry per RAiD, in
ORCID's JSON format. ORCID's id for it (the put code) is kept in
`orcid_entry`, so a later save of the RAiD updates the same entry, and the
entry is deleted when the contributor is removed from the RAiD. A failed
write is recorded on that row (`failure`) for operators; the next save of
the RAiD tries again. If ORCID rejects a researcher's token, the researcher
is marked revoked and nothing more is written until they authenticate again.
Every entry names the organisation that owns the RAiD, because ORCID
requires one; see the ADR.

## Deleting a researcher's data

When a researcher asks for their data to be deleted, an RA administrator
(realm role `orcid-updater-admin`) sends their email, ORCID iD or both to
`POST /admin/researcher-deletions`. The updater removes the entries it wrote
to their ORCID record, revokes its token at ORCID (`POST /oauth/revoke`,
which also revokes the refresh token), then deletes the keyed hash, consent
time, token, put codes and the researcher's invitations, and tells the RAiD
API the researcher is UNAUTHENTICATED.

If ORCID fails or refuses, nothing is deleted and the response is 502; send
the request again. If the researcher has already revoked access at ORCID,
their entries can't be removed: the data held here is still deleted, and
`orcidEntriesLeft` in the response says how many entries they can remove on
ORCID themselves. See the [contract](idl/orcid-updater-openapi-3.1.yaml).

## Importing put codes

An RA that already wrote entries to ORCID with the same ORCID client (RAiD
AU's central updater) imports their put codes, so the updater updates those
entries instead of adding duplicates. An administrator sends a CSV file to
`POST /admin/put-code-imports`:

```
handle,orcidId,putCode
10.82841/86bf1b6c,0000-0002-1825-0097,1234567
```

The iD can be bare or a URL, but must be on the ORCID the updater is
configured for. An entry that already has a put code is left alone, so the
import can be run again. Invalid rows are reported by line number and the
rest are imported. Nothing is written to ORCID until the researcher
authenticates; access tokens are never imported, so every researcher
authenticates again.

## Settings

Set these as environment variables. The updater will not start if any
required setting is missing, and the startup error names each one.

| Environment variable | Required | Notes |
|---|---|---|
| `ORCID_UPDATER_DB_URL` | yes | JDBC URL, e.g. `jdbc:postgresql://db:5432/orcid_updater` |
| `ORCID_UPDATER_DB_USERNAME` | yes | |
| `ORCID_UPDATER_DB_PASSWORD` | yes | Secret |
| `ORCID_UPDATER_ORCID_CLIENT_ID` | yes | |
| `ORCID_UPDATER_ORCID_CLIENT_SECRET` | yes | Secret |
| `ORCID_UPDATER_ORCID_CLIENT_NAME` | yes | Shown to researchers, e.g. `ARDC RAiD Service` |
| `ORCID_UPDATER_ORCID_BASE_URL` | yes | `https://orcid.org`, or `https://sandbox.orcid.org` outside production |
| `ORCID_UPDATER_ORCID_API_URL` | yes | `https://api.orcid.org/v3.0`, or `https://api.sandbox.orcid.org/v3.0` |
| `ORCID_UPDATER_RAID_API_BASE_URL` | yes | The RA's RAiD API |
| `ORCID_UPDATER_RAID_API_CLIENT_ID` | no | Default `orcid-updater`. The updater's own Keycloak client |
| `ORCID_UPDATER_KEYCLOAK_ISSUER_URI` | yes | e.g. `https://iam.example.org/realms/raid` |
| `ORCID_UPDATER_MAIL_HOST` | yes | |
| `ORCID_UPDATER_MAIL_PORT` | no | Default `587` |
| `ORCID_UPDATER_MAIL_USERNAME` | no | Leave unset for a relay without authentication |
| `ORCID_UPDATER_MAIL_PASSWORD` | no | Secret |
| `ORCID_UPDATER_MAIL_START_TLS` | no | Default `true` |
| `ORCID_UPDATER_MAIL_FROM` | yes | Sender on the RA's own domain |
| `ORCID_UPDATER_MAIL_BOUNCE_ADDRESS` | no | Envelope sender (Return-Path): where mail servers send bounces. Unset: `ORCID_UPDATER_MAIL_FROM` |
| `ORCID_UPDATER_EMAIL_HASH_SECRET` | yes | Secret. Keys the email fingerprint kept for "Remember me" |
| `ORCID_UPDATER_TOKEN_ENCRYPTION_KEY` | yes | Secret, at least 32 characters. Encrypts ORCID tokens and the updater's signing key at rest. Changing it makes stored tokens unreadable, and the updater creates a new signing key |
| `ORCID_UPDATER_LINK_ENCRYPTION_KEY` | yes | Secret, at least 32 characters. Seals the email fingerprint inside invitation links, and encrypts an invitation's address until its email is sent. Changing it while emails are waiting means those emails are never sent |
| `ORCID_UPDATER_API_KEY` | yes | Secret. The RAiD API sends it as `X-Api-Key` |
| `ORCID_UPDATER_APP_BASE_URL` | yes | The RA's RAiD app, e.g. `https://app.example.org`. Invitation links and the ORCID redirect URI point into it, and only its origin may call the updater from a browser (CORS) |
| `ORCID_UPDATER_REGISTRATION_AGENCY_NAME` | yes | The RA's name as researchers know it, e.g. `RAiD Australia`. The invitation email is sent in this name, and the app shows it |
| `ORCID_UPDATER_CONTACT_EMAIL` | yes | The RA's contact for researchers' questions and privacy and deletion requests, given in the invitation email and returned to the app for its researcher pages. Not a service point contact |
| `ORCID_UPDATER_INVITATION_EXPIRY` | no | Default `14d`. Counted from when the email is sent |
| `ORCID_UPDATER_INVITATION_LANDING_PAGE_BASE_URL` | no | Default `https://raid.org/`. Only RAiD URLs under this base are fetched to check the landing page; for any other, the email is sent with the title as plain text |
| `ORCID_UPDATER_INVITATION_LANDING_PAGE_CHECK_INTERVAL` | no | Default `15m`. Wait between checks of a landing page that is not live yet |
| `ORCID_UPDATER_INVITATION_LANDING_PAGE_WAIT_LIMIT` | no | Default `3h`, counted from the invitation request. After this the email is sent with the title as plain text |
| `ORCID_UPDATER_INVITATION_LANDING_PAGE_REQUEST_TIMEOUT` | no | Default `10s`. For each check of a landing page |
| `ORCID_UPDATER_INVITATION_SEND_RETRY_INTERVAL` | no | Default `15m`. Wait before trying an invitation email again after a service failure |
| `ORCID_UPDATER_INVITATION_EMAIL_TEMPLATE_DIR` | no | A folder holding the RA's own `invitation.html.mustache` and `invitation.txt.mustache` (see [Invitation email](#invitation-email)). Unset: the built-in wording |
| `ORCID_UPDATER_INVITATION_EMAIL_LOGO_URL` | no | An `https` URL of the RA's logo, shown 40 pixels high in the HTML email's header. Unset: the RA's name instead |
| `ORCID_UPDATER_INVITATION_EMAIL_MAIN_COLOUR` | no | Default `#1F2937` (dark grey). `#RRGGBB` for the header, button and links. White text on it must have a contrast of at least 4.5:1, or the updater will not start |
| `ORCID_UPDATER_INVITATION_EMAIL_FOOTER` | no | A line under "Sent by", e.g. the RA's postal address |
| `ORCID_UPDATER_INVITATION_ALERT_THRESHOLD` | no | Default `5`. Service failures in a row before operators are alerted (see [Health and alerts](#health-and-alerts)) |
| `ORCID_UPDATER_ORCID_WRITE_MAX_ATTEMPTS` | no | Default `3`. Attempts per ORCID write when ORCID returns 5xx or 429, or doesn't respond |
| `ORCID_UPDATER_ORCID_WRITE_INITIAL_BACKOFF` | no | Default `2s`. Wait before the second attempt, doubled before each later one |
| `ORCID_UPDATER_ROR_API_URL` | no | Default `https://api.ror.org/v2`. Looks up the RAiD owner's organisation, which ORCID requires on every entry |
| `ORCID_UPDATER_WORK_POLL_INTERVAL` | no | Default `5s`. How often each instance looks for queued work |
| `ORCID_UPDATER_WORK_BATCH_SIZE` | no | Default `20`. Items taken per look |
| `ORCID_UPDATER_WORK_MAX_ATTEMPTS` | no | Default `5`. Attempts per item while the RAiD API or Keycloak can't be reached |
| `ORCID_UPDATER_WORK_INITIAL_BACKOFF` | no | Default `30s`. Wait before the second attempt, doubled before each later one |
| `ORCID_UPDATER_WORK_CLAIM_TIMEOUT` | no | Default `5m`. How long an instance may hold an item before another may take it over |
| `ORCID_UPDATER_WORK_OVERDUE_AFTER` | no | Default `10m`. How long past due an item no instance holds must be to count as overdue (see [Metrics](#metrics)) |
| `ORCID_UPDATER_BOUNCE_IMAP_HOST` | no | The bounce mailbox's IMAP server (see [Bounces](#bounces)). Unset: bounces are not read |
| `ORCID_UPDATER_BOUNCE_IMAP_PORT` | no | Default `993` |
| `ORCID_UPDATER_BOUNCE_IMAP_USERNAME` | with a host | |
| `ORCID_UPDATER_BOUNCE_IMAP_PASSWORD` | with a host | Secret |
| `ORCID_UPDATER_BOUNCE_IMAP_SSL` | no | Default `true` (IMAP over TLS). `false` only for a local test server |
| `ORCID_UPDATER_BOUNCE_FOLDER` | no | Default `INBOX` |
| `ORCID_UPDATER_BOUNCE_POLL_INTERVAL` | no | Default `5m` |
| `ORCID_UPDATER_BOUNCE_BATCH_SIZE` | no | Default `50`. Messages read per poll |
| `ORCID_UPDATER_MANAGEMENT_PORT` | no | Port for health and Prometheus metrics (see [Metrics](#metrics)). Unset: no metrics, health on port 8090 |

The updater listens on port 8090, and on `ORCID_UPDATER_MANAGEMENT_PORT`
when it is set. Don't route the management port to the internet.

## Invitation email

The email has an HTML and a plain-text version with the same words. It is
sent in the registration agency's name on behalf of the service point, and
tells the researcher:

* who named them on which project, linking the title to the RAiD's landing
  page when it is live;
* that the email is for their address only;
* what a RAiD is;
* what they are asked to allow: the updater adds and keeps up to date an
  entry on their ORCID record for this project, and for every other project
  registered with the RA that names their iD;
* how to withdraw permission at ORCID ("Trusted parties"), and that entries
  already added stay;
* when the link stops working, and that nothing changes if they do nothing;
* whom to contact if unsure the email is genuine.

The subject is fixed: "Confirm your ORCID iD for a research project".

By default the email carries no ARDC branding. An RA brands it with
`ORCID_UPDATER_INVITATION_EMAIL_LOGO_URL`, `_MAIN_COLOUR` and `_FOOTER`.

### Using your own wording

Copy the built-in templates from
[src/main/resources/email](src/main/resources/email), change them, and set
`ORCID_UPDATER_INVITATION_EMAIL_TEMPLATE_DIR` to the folder holding both
files. They are [Mustache](https://mustache.github.io/mustache.5.html)
templates. In the HTML version every value is HTML-escaped. Templates are
checked at startup: the updater will not start if a file is missing, its
syntax is broken, it uses an unknown placeholder, or it leaves out a
required one.

| Placeholder | Required | Value |
|---|---|---|
| `recipientEmail` | yes | The researcher's address |
| `link` | yes | The sign-in link |
| `agencyName` | yes | `ORCID_UPDATER_REGISTRATION_AGENCY_NAME` |
| `contactEmail` | yes | `ORCID_UPDATER_CONTACT_EMAIL` |
| `raidTitle` | no | The RAiD's primary title |
| `raidHandle` | no | e.g. `10.82841/86bf1b6c` |
| `landingPageUrl` | no | The RAiD's landing page; empty when it was not live in time or the RAiD is embargoed. Use `{{#landingPageUrl}}…{{/landingPageUrl}}` |
| `servicePointName` | no | The service point that named the researcher; the agency's name when the RAiD API has none |
| `clientName` | no | `ORCID_UPDATER_ORCID_CLIENT_NAME`, the name ORCID shows when asking for permission |
| `expiryDate` | no | The day the link stops working, e.g. `9 November 2026` |
| `raidInfoUrl` | no | `https://www.raid.org` |
| `logoUrl`, `mainColour`, `footer` | no | The branding settings; `logoUrl` and `footer` are empty when unset |

Keep the required placeholders in both files: the recipient notice, the
link and the contact are what let a researcher tell a genuine email from a
phishing one.

## Bounces

A mail server can accept an invitation email and the recipient's mail
server bounce it later, for example when the mailbox doesn't exist. The
bounce goes to the envelope sender, not back to the updater. To have the
updater act on bounces, give it a mailbox to read:

1. Create a mailbox for bounces, e.g. `orcid-updater-bounces@example.org`,
   used for nothing else.
2. Set `ORCID_UPDATER_MAIL_BOUNCE_ADDRESS` to it, so bounces go there.
3. Set `ORCID_UPDATER_BOUNCE_IMAP_HOST`, `_USERNAME` and `_PASSWORD` so the
   updater can read it.

Every invitation email has a Message-ID that names its invitation, with a
tag keyed from `ORCID_UPDATER_LINK_ENCRYPTION_KEY`, so a forged bounce
can't end someone else's invitation. Each instance reads unread messages
every `ORCID_UPDATER_BOUNCE_POLL_INTERVAL`. The updater acts only on a
delivery status notification (RFC 3464) that reports a permanent failure
(`Status: 5.x.x`) and quotes an invitation email's Message-ID:

* the invitation fails and its link stops working;
* the contributor's status becomes `AUTHENTICATION_FAILED`, so the minter
  can correct the address;
* a 5.7.x status (security or policy, such as SPF, DKIM or DMARC failing)
  also counts as a service failure, because it is the RA's mail setup, not
  the address (see [Health and alerts](#health-and-alerts));
* the bounce is deleted.

Anything else is marked read and left for operators: temporary failures and
delays, auto-replies, bounces of other mail, and bounces in a format that
isn't RFC 3464. A bounce for an invitation that was already used or has
ended is deleted and changes nothing. If the mailbox can't be read, the
updater logs an error each poll; bounces wait in the mailbox until it can.

Changing `ORCID_UPDATER_LINK_ENCRYPTION_KEY` means bounces of emails sent
before the change are no longer recognised.

## Health and alerts

* `GET /livez` on port 8090: use this to restart the updater.
* `GET /readyz` on port 8090: use this to send it traffic.
* `GET /actuator/health`: use this to alert operators. It is on port 8090,
  or on the management port when `ORCID_UPDATER_MANAGEMENT_PORT` is set. It
  also reports `DOWN` when invitation emails keep failing, so don't restart
  on it: a restart can't fix the mail server.

`/actuator/health/liveness` and `/actuator/health/readiness` give the same
answers as `/livez` and `/readyz`, on whichever port has `/actuator/health`.
Probe `/livez` and `/readyz` so the checks don't change when you set a
management port.

Inside the container, run
`java -cp /opt Status http://localhost:8090/livez`.

Invitation sending counts service failures in a row, across every instance:
the mail server unreachable, refusing the updater's credentials or failing
temporarily, a stored address that can't be decrypted, a landing page
not live within the wait limit (the email is still sent), and a bounce on
security or policy grounds (5.7.x). After
`ORCID_UPDATER_INVITATION_ALERT_THRESHOLD` of them the updater:

* reports `invitationEmail` and the overall health as `DOWN`;
* logs an error naming the last failure, and another on each further failure;
* sets the gauge `orcid.updater.invitation.send.consecutive.failures`
  (outcomes are counted in `orcid.updater.invitation.sends`; see
  [Metrics](#metrics)). Alert on the gauge, on health or on the error log.

The next email the mail server accepts with no wait-limit failure ends the run,
and health returns to `UP`. A rejected or bounced address is the recipient's
problem, so it is never counted. No log line or health detail contains an email address.

## Metrics

Set `ORCID_UPDATER_MANAGEMENT_PORT` (for example `8091`) and scrape
`GET /actuator/prometheus` on that port with Prometheus, or with any agent
that reads the Prometheus text format. The port needs no credential, so
make it reachable only from your monitoring: never route it to the
internet. Setting it moves every actuator endpoint, `/actuator/health`
included, to that port. Port 8090 then serves only the updater's API and
`/livez` and `/readyz`, and never serves metrics.

```yaml
scrape_configs:
  - job_name: orcid-updater
    metrics_path: /actuator/prometheus
    static_configs:
      - targets: ["orcid-updater.internal:8091"]
```

The updater's own meters (Prometheus names in brackets):

| Meter | Type | Tags | What it counts |
|---|---|---|---|
| `orcid.updater.invitation.sends` (`orcid_updater_invitation_sends_total`) | counter | `outcome`: `sent`, `sent_after_wait_limit`, `address_rejected`, `service_failure`, `bounced`, `bounced_on_policy` | Invitation send attempts and bounces |
| `orcid.updater.invitation.send.consecutive.failures` (`orcid_updater_invitation_send_consecutive_failures`) | gauge | | Service failures in a row, across every instance (see [Health and alerts](#health-and-alerts)) |
| `orcid.updater.id.replacements` (`orcid_updater_id_replacements_total`) | counter | `outcome`: `REPLACED`, `TYPED_ID_GONE`, `REJECTED`, `RAID_NOT_FOUND` | Typed iDs replaced with the iD the researcher signed in with |
| `orcid.updater.work.failed` (`orcid_updater_work_failed`) | gauge | `kind`: `STATUS`, `RAID_SYNC`, `ID_REPLACEMENT`, `INVITATION_SEND` | Work items that ran out of attempts and wait for operators (`failed_at` set). Cleared when the same item is queued again |
| `orcid.updater.work.overdue` (`orcid_updater_work_overdue`) | gauge | `kind`, as above | Work items due more than `ORCID_UPDATER_WORK_OVERDUE_AFTER` ago that no instance holds: the worker has stopped or can't keep up |
| `orcid.updater.orcid.write.failed` (`orcid_updater_orcid_write_failed`) | gauge | | ORCID entries whose last write failed. Not retried in the background: tried again when the RAiD is next saved |
| `orcid.updater.work.poll.failures` (`orcid_updater_work_poll_failures_total`) | counter | | Polls of the work queue that failed as a whole, for example with the database down |

Every outcome is published at zero from startup. The counters count this
instance only, so sum them across instances. The gauges are read from the
database when scraped, so every instance reports the same value, the
values survive restarts, and they keep reporting when the worker has
stopped. When the database can't be read, a gauge reports no data (`NaN`)
rather than zero. No metric or tag holds an ORCID iD, an email address or a
token. Spring Boot's standard JVM, HTTP and database pool metrics are
published as well.

### Suggested alert rules

Take the maximum of a gauge across instances and the sum of a counter's
increase. In Prometheus:

```yaml
groups:
  - name: orcid-updater
    rules:
      - alert: OrcidUpdaterWorkFailed
        # an item ran out of attempts; its failure column says why
        expr: max by (kind) (orcid_updater_work_failed) > 0
      - alert: OrcidUpdaterWorkOverdue
        # the worker has stopped or can't keep up
        expr: max by (kind) (orcid_updater_work_overdue) > 0
        for: 15m
      - alert: OrcidUpdaterWorkPollFailing
        expr: sum(increase(orcid_updater_work_poll_failures_total[15m])) > 0
      - alert: OrcidUpdaterOrcidWritesFailing
        # failed entries stay failed until their RAiD is saved again, so alert on a rise
        expr: max(delta(orcid_updater_orcid_write_failed[1h])) > 0
      - alert: OrcidUpdaterIdReplacementRejected
        # the RAiD API refused to replace a typed iD, e.g. the RAiD already lists the signed-in iD
        expr: sum(increase(orcid_updater_id_replacements_total{outcome="REJECTED"}[1h])) > 0
      - alert: OrcidUpdaterInvitationEmailsFailing
        # the same condition that sets invitationEmail DOWN; use your ORCID_UPDATER_INVITATION_ALERT_THRESHOLD
        expr: max(orcid_updater_invitation_send_consecutive_failures) >= 5
```

Each alert names a condition, not its cause: look in the updater's log,
and in the `failure` column of `work_item` or `orcid_entry`, for the
cause.

## Local development

From the repository root, with the RAiD API's stack running for Keycloak
(`./gradlew :api-svc:raid-api:dockerComposeUp`):

```bash
./gradlew :orcid-updater:dockerComposeUp      # PostgreSQL on 7433, Mailpit on 1025 (web UI on 8025)
./gradlew :orcid-updater:bootRun -Dspring.profiles.active=dev
```

## Tests

```bash
./gradlew :orcid-updater:test      # unit tests, run by CI
./gradlew :orcid-updater:intTest   # boots the updater against PostgreSQL and Keycloak in Testcontainers (needs Docker)
./gradlew :api-svc:idl-raid-v2:openApiValidate --input="$PWD/orcid-updater/idl/orcid-updater-openapi-3.1.yaml"
```

## Container image

```bash
./gradlew :orcid-updater:buildDocker -PimageName=orcid-updater:latest
```
