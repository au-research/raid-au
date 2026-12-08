# RAID-1105: log the cause of updater connection failures

- Story: [RAID-976](https://ardc.atlassian.net/browse/RAID-976)
- Sub-task: [RAID-1105](https://ardc.atlassian.net/browse/RAID-1105)
- PR: [#824](https://github.com/au-research/raid-au/pull/824)

## Why

In the iD replacement check in test on 7 December 2026, one ORCID sign-in
failed with 502 ORCID_SIGN_IN_FAILED. The only log line was
`ORCID token exchange failed: ResourceAccessException`. That doesn't say
whether the connection was refused or reset, timed out, or failed on DNS or
TLS. The updater's Keycloak token request had the same gap and logged no cause
at all.

## What changed

- **New helper:** `net/ConnectionFailure.describe` gives the most specific
  cause's type and message, for example `SocketException: Connection reset`.
  ORCID iDs are redacted, and the message is capped at 200 characters.
- **Where it's used:**
  - the ORCID token exchange;
  - ORCID token revocation;
  - the updater's Keycloak token request.
- **No secrets in the text:** a connection error's message holds the host, URL
  or network error, never the request body. The client secret, authorisation
  code, tokens and client assertion therefore can't appear in it.
- **Unchanged:**
  - the researcher's response (502 ORCID_SIGN_IN_FAILED, with the same detail);
  - `InvitationEmailSender`, which hides the cause on purpose because it can
    contain the recipient's address.

Out of scope: connect and read timeouts on the updater's HTTP clients.

## Tests

- Unit tests: 286 run, 0 failures.
  - New: `ConnectionFailureTest`, and `SignInControllerTest.orcidUnreachable`.
  - Tighter assertions in `OrcidOAuthClientTest` and `ServiceTokenClientTest`.
- Mutation check: with the old behaviour put back, 9 of the 20 tests in those
  classes fail.
- Integration tests, run locally: 56 run, 0 failures, 1 skipped (the ORCID
  sandbox test, which needs a token file).
- Compiles with `--release 17`.
