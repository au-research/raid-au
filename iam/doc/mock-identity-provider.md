# Mock Identity Provider for e2e Tests

This guide explains how to set up a mock upstream identity provider so that an end-to-end
test can complete a brokered sign-in without a real Google, AAF or ORCID account.

Automated sign-in against the real providers is not practical. They use CAPTCHAs, two-factor
authentication and bot detection, and their terms of use do not allow it. The mock gives
the tests a login page they control, while the rest of the flow (the Keycloak broker, the
first broker login flow and the attribute mappers) runs for real.

> **Never use this on demo or production.** It creates a user with a known password.

## What it creates

`scripts/configure-mock-idp.sh` creates:

| Item | Where | Value |
|------|-------|-------|
| Mock realm | Same Keycloak | `mock-idp` |
| Mock client | `mock-idp` realm | `raid-broker` (test-only secret) |
| Mock user | `mock-idp` realm | username `mock-orcid-user`, password `mock-orcid-password`, name Mock Researcher |
| Test identity provider | `raid` realm | alias `mock-orcid`, display name "Mock ORCID (test only)" |

The `mock-orcid` provider uses the same first login flow (`first broker login`), sync mode
and attribute mappers as the real ORCID provider described in
[orcid-identity-provider.md](orcid-identity-provider.md): `given_name` to `firstName`,
`family_name` to `lastName`, and `sub` to the `orcid` attribute. Because of that, a test
checks the same mapping behaviour that real ORCID users get.

The `orcid` attribute holds the mock user's Keycloak ID (a UUID), not a real ORCID iD.

The alias is `mock-orcid`, not `orcid`, so it cannot collide with a real ORCID provider in
the same realm. The login theme renders an unknown alias with the AAF wording and no icon.
That is acceptable for a test-only button.

## Run it

Start the local stack, then run:

```bash
KC_URL=http://localhost:8001 KC_ADMIN=admin KC_ADMIN_PASSWORD=admin \
./scripts/configure-mock-idp.sh
```

The script is idempotent, so it is safe to re-run. It needs `curl` and one of `jq`,
`python3` or `python`.

| Variable | Default | Purpose |
|----------|---------|---------|
| `KC_URL` | `http://localhost:8001` | Keycloak address the browser uses |
| `KC_INTERNAL_URL` | `http://localhost:8080` for a local `KC_URL`, otherwise `KC_URL` | Address the `raid` realm uses to call the mock realm (token, userinfo, certs) |
| `KC_REALM` | `raid` | Realm that gets the test provider |
| `MOCK_REALM` | `mock-idp` | Realm that plays the upstream provider |
| `IDP_ALIAS` | `mock-orcid` | Alias of the test provider |
| `ALLOW_MOCK_IDP` | unset | Set to `true` to run against a non-local Keycloak |

### Why two URLs

In the local Docker stack, Keycloak listens on port 8080 inside its container and is mapped
to 8001 on the host. The browser uses `localhost:8001`. When the `raid` realm calls the mock
realm itself, `localhost:8001` points back at the container and fails, so it must use
`localhost:8080`. The script sets the mock realm's frontend URL to `KC_URL`, so the issuer
stays the same whichever address is used.

## Safety

The script refuses to run unless `KC_URL` is `localhost` or `127.0.0.1`. To use it on a
disposable CI Keycloak with another hostname, set `ALLOW_MOCK_IDP=true`. The test provider
and user are not part of [raid-realm.json](../realms/raid-realm.json) and must not be added
to it, because that file is the starting point for every environment.

## Missing provider: skip or fail

The brokered sign-in tests (`e2e/tests/11-brokered-login.spec.ts`) skip when the realm has no
`mock-orcid` provider. Set `E2E_REQUIRE_MOCK_IDP=true` to make a missing provider a failure
instead. The GitHub CI e2e workflow sets it, because it runs the script first, so a broken
mock setup cannot pass silently.

Leave it unset anywhere the suite runs against a shared Keycloak that must not have the mock.
For example, the CDK branch pipeline runs `npm run e2e` against the test Keycloak with
`CI=true`. The tests skip there, which is the intended result.

## Try it by hand

1. Open the app (`http://localhost:7080`) in a private window. It redirects to the Keycloak
   login page.
2. Choose "Mock ORCID (test only)".
3. Sign in as `mock-orcid-user` with the password above.
4. You return to the app signed in. Under **Users** in the `raid` realm, the new user has
   First name `Mock`, Last name `Researcher` and an `orcid` attribute.

A new user has no service point, so the app shows the service point request message until
the user joins a group.
