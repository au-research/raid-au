# RAID-1107: hold mismatched-iD sign-ins unless the invited email matches

- Story: [RAID-976](https://ardc.atlassian.net/browse/RAID-976)
- Sub-task: [RAID-1107](https://ardc.atlassian.net/browse/RAID-1107)
- PR: [#826](https://github.com/au-research/raid-au/pull/826)

## Why

Before this change, a researcher who signed in with a different iD from the
one the minter typed replaced that iD on the RAiD at once. Anyone holding the
invitation link could put their own iD on someone else's RAiD.

A sandbox check on 8 December 2026 showed that ORCID's `/email` read returns
addresses shared with trusted parties, each with a `verified` flag. It returns
nothing for addresses set to Only me. The fix uses that check where it can
(option A), and has the minter decide when it can't (option B).

## What changed

- **Email check:** for a different iD, the updater reads the verified
  addresses on the signed-in record. It compares HMAC fingerprints with the
  invited address, which is sealed in the link and now always kept in
  `oauth_state.invited_email_hash`.
  - **Match:** the iD is replaced, as before.
  - **Anything else:** the sign-in is held.
- **Held sign-in:**
  - The RAiD shows `MISMATCHED_ID`.
  - Nothing is written to ORCID, and no consent is recorded.
  - A minter who can edit the RAiD sees the signed-in iD at
    `GET /held-sign-ins?handle=`.
  - The hold ends when the RAiD names that iD, when a newer invitation is sent,
    or when it lapses after the invitation expiry.
- **Remember me with a different iD:** goes through the same replacement queue
  instead of silently reusing the stored token.
- **RAiD API:** `MISMATCHED_ID` is added to `ContributorStatus` and the
  OpenAPI specs.
- **Migration:** V10 (`oauth_state.invited_email_hash`, and
  `invitation.hold_expires_at` and `hold_ended_at`).
- **ADR:** a dated amendment records the new status value.
- **Refactor:** ticket references are removed from the touched files.

## Deploy order and caveats

- Deploy the API before the updater.
- V10 is numbered after V7 to V9 on the RAID-1092 and RAID-1093 branches.
  Applying it to the test DB first would break a later 1092 deploy unless
  Flyway runs out of order.
- Merging 976 into 1092 will conflict in `InvitationService`.

## Open questions

- Should a held researcher's token be revoked when the hold lapses?
- Is `MISMATCHED_ID` the right status name?
- The app needs a label and a held-sign-ins view (RAID-977).

## Tests

- Updater unit tests: 312 run, 0 failures.
- Updater integration tests, run locally: 69 run, 0 failures, 1 skipped (the
  ORCID sandbox test).
- Compiles with `--release 17`.
- API unit tests pass. API integration tests have not been run.
