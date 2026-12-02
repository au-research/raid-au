### The ORCID invitation email waits for the RAiD's landing page, holding the address encrypted

* Status: proposed
* Who: proposed by RL
* When: 2026-12-02
* Related: RAID-1092 (story), RAID-1097 (this change), RAID-1002 (invitations
  hold no email address), [per-RA ORCID updater ADR](2026-10-23_per-ra-orcid-updater.md)


# Context

The invitation email names the RAiD's title. RAID-1092 asks for the title to
link to the RAiD's landing page, and for the email to be sent only once that
page is live. Landing pages are built some time after a RAiD is saved (ARDC
builds them hourly), so the email can no longer be sent while the app's
`POST /invitations` request is open.

Until now the updater sent the email inside that request and stored no email
address at all (Decision on RAID-1002, 2026-10-26). The fingerprint travels
encrypted in the link, and is stored only if the researcher ticks
"Remember me".

What a landing page returns before it exists was checked on 2026-12-01:

* `https://raid.org/<handle>` returns 404 until the identifier is
  registered, then redirects at once, before the page is built.
* ARDC's page host then answers **HTTP 200** with an empty error page.
* An embargoed RAiD's page is a stub without the title.


# Decision

* `POST /invitations` stores the invitation and queues an `INVITATION_SEND`
  work item. The response says the email is queued (`emailQueued`), with no
  expiry yet.
* Until the email is sent, the address is stored encrypted with AES-GCM,
  keyed from `link-encryption-key` under its own label, with the invitation
  id as associated data. It is deleted when the email is sent, and when an
  unsent invitation expires. The address is never stored in plain text or
  logged.
* The link token is issued, and the expiry starts, when the email is sent.
  Until then `expires_at` holds an upper bound (wait limit plus expiry), so
  a waiting invitation counts as pending.
* The worker checks the RAiD's identifier URL, taken from the RAiD API, not
  from the request. A page is live when, after redirects, it returns HTTP
  200 and contains the RAiD's handle. HTTP status alone is not enough (see
  above). The handle test does not depend on any one agency's page markup.
* Only URLs under `invitation.landing-page.base-url` (default
  `https://raid.org/`) are requested. For any other URL, the email is sent
  with the title as plain text.
* The page is checked every `check-interval` (default 15 minutes) until it
  is live or `wait-limit` (default 3 hours) has passed. After that, the email
  is sent with the title as plain text. An embargoed RAiD's email is sent at
  once with a plain-text title.
* A failed send is retried by the work queue, like an unreachable RAiD API.


# Consequences

* The app can no longer learn of a failed send from the response. The
  contributor's status shows it instead, under RAID-1099.
* Changing `link-encryption-key` while emails are waiting means those emails
  are never sent. The worker logs an error and the invitation expires.
* A researcher-data deletion by iD removes waiting invitations with their
  encrypted addresses. A deletion by email address alone cannot find a
  waiting invitation, because the address is not hashed until the send.
  It is deleted within the wait limit in the normal case.
* During a rolling deploy, an older instance may claim an `INVITATION_SEND`
  item, fail on the unknown kind, and leave it until its claim times out.
  That is the same behaviour as when `ID_REPLACEMENT` was added.
* `POST /invitations` no longer returns 502 `EMAIL_DELIVERY_FAILED`, and
  `emailSent` is renamed `emailQueued`. Nothing calls the endpoint yet
  (RAID-977 is in progress), so no client changes.
