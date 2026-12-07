# RAID-1107: replace a different iD only when the invited email confirms it

- Story: [RAID-976](https://ardc.atlassian.net/browse/RAID-976)
- Sub-task: [RAID-1107](https://ardc.atlassian.net/browse/RAID-1107)
- PR: [#826](https://github.com/au-research/raid-au/pull/826)

## Why

On `feature/RAID-976`, a researcher who signed in with a different iD from the
one the minter typed replaced that iD on the RAiD at once. Anyone holding the
invitation link could put their own iD on someone else's RAiD.

A sandbox check on 8 December 2026 showed that ORCID's `/email` read (with
`/read-limited`) returns the addresses a researcher shares with trusted
parties, each with a `verified` flag. It returns nothing for addresses set to
Only me.

## What changed

- **Email check:** when ORCID returns a different iD, the updater reads that
  record's verified addresses with the new token. It compares HMAC
  fingerprints with the invited address, which is sealed in the link and now
  always kept with the sign-in in progress (`oauth_state.invited_email_hash`,
  migration V10).
  - **Match:** the typed iD is replaced, as before.
  - **No match, or no visible verified address:** 409 `ORCID_ID_MISMATCH`.
    The response carries `orcidId` and `typedOrcidId`.
  - **The read fails:** 502 `ORCID_SIGN_IN_FAILED`.
  - In both refusal cases, nothing is stored, the token is dropped and the
    invitation link still works.
- **Remember me with a different iD:** a new invitation to an address
  remembered under another iD now queues the replacement of the typed iD.
  Before, it reported the remembered iD as AUTHENTICATED but left the typed
  one on the RAiD.
- **Metric:** counter `orcid.updater.signin.email.checks`, tagged `outcome`.
- **Refactor:** ticket references are removed from the touched files.

A first version held the mismatched sign-in for the minter, with a new
`MISMATCHED_ID` status in the RAiD API and a minter-only endpoint. It was cut
back to a refusal. That design needed every agency to upgrade the API first,
plus app work, for a small gain: the minter seeing the signed-in iD without
the researcher telling them.

## Deploy notes

- V10 is numbered after V7 to V9 on the RAID-1092 and RAID-1093 branches.
  Applying it to the test database first would break a later 1092 deploy
  unless Flyway runs out of order.
- Merging 976 into 1092 will conflict in `InvitationService`.
- The app needs a message for 409 `ORCID_ID_MISMATCH` (RAID-977).

## Tests

- Updater unit tests: 304 run, 0 failures.
- Updater integration tests, run locally: 60 run, 0 failures, 1 skipped (the
  ORCID sandbox test).
- Compiles with `--release 17`.
- The RAiD API change is now only a test comment and display name; its
  integration tests compile.
