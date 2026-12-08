### Invitation send failures set AUTHENTICATION_FAILED; repeated service failures alert operators through health

* Status: proposed
* Who: proposed by RL
* When: 2026-12-02
* Related: RAID-1092 (story), RAID-1099 (this change),
  [invitation email waits for the landing page](2026-12-02_invitation-email-waits-for-landing-page.md),
  [per-RA ORCID updater ADR](2026-10-23_per-ra-orcid-updater.md)


# Context

Since the invitation email is sent in the background, nobody learns of a
failed send from the invitation request, and the updater has no way to
contact the minter (Decision, 2026-11-30, Matthias). The Decision on
RAID-1092 (2026-12-02, Rob) set the outcome:

* after a failure to send, the contributor's status is AUTHENTICATION_FAILED,
  a value the RAiD API already has;
* a recipient failure is a rejection of the address while sending; a service
  failure is the mail server unreachable or refusing the updater's
  credentials, or a RAiD reaching the landing page wait limit;
* operators are alerted after 5 service failures in a row (configurable),
  by health DOWN, a metric and an error log line, with no email address and
  nothing specific to AWS.

Over plain SMTP, only rejections while sending are visible. A relay that
accepts a message and bounces it later sends the bounce to the sender's
address, which the updater never reads. Handling bounces is a separate
ticket.

`/actuator/health` was the documented container health check, and an
orchestrator that restarts on it would restart the updater during a mail
outage, which can't help and takes the researcher endpoints down.


# Decision

* A permanent (5xx) rejection of the recipient while sending is a recipient
  failure, unless its enhanced status code is 5.7.x (security or policy, for
  example "relaying denied"). That is the updater's setup, so it is a
  service failure. An address that can't be parsed is a recipient failure.
  Everything else, including temporary (4xx) rejections and a message
  refused after its recipient was accepted, is a service failure.
* A recipient failure ends the invitation at once. The invitation records
  `send_failed_at`, the encrypted address is deleted and the status becomes
  AUTHENTICATION_FAILED. A later save with a corrected address creates a
  new invitation.
* A service failure leaves the invitation waiting. The email is tried again
  every `send-retry-interval` (default 15 minutes) until the invitation's
  provisional expiry. An invitation that expires unsent is recorded as
  failed, so its status also becomes AUTHENTICATION_FAILED. A stored address
  that can't be decrypted (a changed `link-encryption-key`) ends the
  invitation and counts as a service failure.
* Status precedence: token, then a pending invitation, then the newest
  invitation failed to send, then revoked, then unauthenticated.
* The run of service failures is kept in the database
  (`invitation_send_health`), so it is shared by every instance and survives
  restarts. An email the mail server accepts ends the run, unless it was sent
  only after the landing page wait limit, which adds to it. A rejected
  address neither adds to nor ends the run.
* At `alert-threshold` (default 5) the updater logs an error naming the last
  failure, and again on each further failure. The `invitationEmail` health
  indicator, and so `/actuator/health`, reports DOWN until the run ends.
  Gauge `orcid.updater.invitation.send.consecutive.failures` and counter
  `orcid.updater.invitation.sends` (by outcome) are registered.
* `invitationEmail` is not in the liveness or readiness groups. The README
  now tells RAs to restart on `/actuator/health/liveness`, route traffic on
  `/actuator/health/readiness` and alert on `/actuator/health`.
* SMTP connect, read and write timeouts are set (30, 60 and 60 seconds).
  Jakarta Mail waits forever by default, so a mail server that stopped
  answering would have held the worker instead of counting as a failure.
* No log line, failure text or health detail contains an address. Only the
  SMTP reply code and enhanced status code are kept from the server's reply,
  because its text often repeats the address.


# Consequences

* Member API integrators can now see AUTHENTICATION_FAILED from the updater.
  The RAiD API already accepts it, so nothing changes there; the app
  (RAID-977) needs to show it.
* A relay that answers a misconfiguration with a 5xx reply that has no
  enhanced status code, or with a code outside 5.7.x, is taken for a
  rejected address. Each invitation then fails at once and no alert is
  raised. Bounce handling, raised separately, would also catch this.
* An RA that keeps its orchestrator health check on `/actuator/health` will
  see restarts while invitation sending is failing. No RA runs the updater
  yet, so the README change is enough.
* The meters are not published anywhere yet. Only health is exposed, so
  RAs alert on health or the error log until a metrics endpoint or exporter
  is added. (Since added: [metrics on a separate management port](2026-12-04_orcid-updater-metrics-management-port.md).)
* The service failure retry does not use the work queue's attempt limit and
  backoff: an outage of any length is retried until the invitation expires,
  and the work item never records `failed_at` for a send.
* During a rolling deploy, an older instance does not know `send_failed_at`
  and treats a failed invitation as still pending until it is replaced.
