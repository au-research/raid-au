### Invitation email bounces are read from an RA's IMAP mailbox and matched by Message-ID

* Status: proposed
* Who: proposed by RL
* When: 2026-12-03
* Related: RAID-1092 (story), RAID-1100 (this change),
  [invitation send failures and alerts](2026-12-02_invitation-send-failures-and-alerts.md),
  [per-RA ORCID updater ADR](2026-10-23_per-ra-orcid-updater.md)


# Context

The updater sees only rejections while sending. When a relay accepts an
invitation email and the recipient's mail server bounces it later, the
bounce goes to the envelope sender and the updater never learns of it. The
invitation stays AWAITING_AUTHENTICATION until it expires, and the minter
can't correct the address.

Each RA runs its own updater and SMTP server, and most RAs aren't on AWS, so
the answer can't be a provider's bounce notifications (for example SES). The
updater deletes the address once the email is sent, so a bounce can't be
matched by address.

Decisions (Rob, 2026-12-03): match by Message-ID; a 5.7.x bounce counts as a
service failure; delete only bounces that were matched and acted on.


# Decision

* Every invitation email gets the Message-ID
  `<invitation.<id>.<tag>@<sender's domain>>`. The tag is HMAC-SHA-256 of
  the id, keyed from `link-encryption-key`, truncated to 128 bits, so
  only someone who received the email can quote a valid one.
  `JavaMailSenderImpl` keeps a Message-ID set before it saves the message.
* Per-message return paths (VERP) were not chosen: `JavaMailSenderImpl`
  can't set the envelope sender per message, and they need the RA's mail
  server to support plus addressing. Most mail servers' bounces quote the
  original headers or message.
* New optional `mail.bounce-address` sets the envelope sender
  (`mail.smtp.from`), so bounces go to a mailbox the RA chooses.
* New optional `bounce.*` settings: an IMAP mailbox the updater polls
  (default every 5 minutes, 50 messages, IMAP over TLS). With no host, the
  updater behaves as before.
* Only RFC 3464 delivery status notifications are read. One counts when a
  recipient block has `Action: failed` and a `5.x.x` status, and exactly one
  valid invitation Message-ID is quoted (in the report's references, the
  returned headers or the returned message).
* A counted bounce sets `send_failed_at` and moves `expires_at` to now. The
  link then reports expired, the existing "pending" queries leave the
  invitation out, and the status becomes AUTHENTICATION_FAILED. Migration V9
  relaxes the V8 constraint, which required a failed invitation to be
  unsent.
* A 5.7.x bounce (security or policy, such as SPF, DKIM or DMARC) also
  counts as a service failure towards the operator alert, consistent with a
  5.7.x rejection while sending. Other bounces count as `bounced`, not as
  service failures.
* Matched bounces are deleted, including one for an invitation that was
  already used or ended. Everything else is marked read and left for
  operators. A message whose handling fails (for example the database is
  down) is marked unread again, so the next poll retries it.
* Every instance polls; handling the same bounce twice changes nothing.
* Nothing logged keeps an address: only the invitation id and status code.


# Consequences

* RAs that want bounces handled must provide a mailbox reachable over IMAP,
  and set the bounce address. RAs that don't are no worse off than before.
* Bounces that aren't RFC 3464 (some older or unusual mail servers), or that
  quote neither the headers nor the message, are left for operators.
* Changing `link-encryption-key` orphans bounces for emails sent before the
  change.
* A mailbox that can't be read is logged as an error each poll, but doesn't
  affect health.
* Bounces are counted under
  `orcid.updater.invitation.sends` (outcomes `bounced` and
  `bounced_on_policy`), which RAID-1093 will publish.
* During a rolling deploy, an older instance sets its own Message-ID, so
  bounces of the emails it sends aren't matched.
