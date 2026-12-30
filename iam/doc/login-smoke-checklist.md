# Sign-in Smoke Checklist (Google, AAF and ORCID)

Use this checklist to confirm that sign-in works through each real identity provider after
a release. It is a manual check because the automated tests cannot use real third-party
accounts. Google, AAF and ORCID block automated sign-in, and their terms of use do not
allow it.

The automated tests cover the rest. They check the login page buttons and redirects, and
the full brokered sign-in against a mock provider. See
[mock-identity-provider.md](mock-identity-provider.md). This checklist covers only what
those tests cannot: the real providers.

## Who runs it and when

- **Who:** a tester, using their own account for each provider. A developer reviews this
  document and helps if a step fails.
- **When:** after each release to the demo environment. Run it on production only where ARDC
  policy allows, and confirm that with the service owner first.
- **Time:** about 15 minutes for all three providers.

## Before you start

- [ ] Note the environment under test and the release version.
- [ ] Have a working account for each provider you plan to check:
  - **Google:** a personal Google account.
  - **AAF:** an account at an Australian university or research organisation that is part of
    the Australian Access Federation.
  - **ORCID:** an ORCID account. Set the name on the record to **public** visibility,
    otherwise the app cannot show your name (see the notes below).
- [ ] Use a private (incognito) browser window for each provider, so an earlier session
  cannot hide a problem. Close it before starting the next provider.
- [ ] Do not use shared or service accounts, and do not record passwords in the results.

## Login page

- [ ] Open the app. You are redirected to the Keycloak sign-in page.
- [ ] The page shows a button for each of: Google, AAF (institution) and ORCID.
- [ ] Each button has a readable label and a short line of helper text.
- [ ] The "Which sign-in option is right for me?" link opens a help panel.
- [ ] The service policy and privacy policy links in the footer open.

## For each provider (Google, AAF, ORCID)

Repeat these steps once per provider, in a fresh private window.

1. [ ] Click the provider's button. A "redirecting" message may show briefly.
2. [ ] You arrive on the provider's own sign-in page, not an error page.
3. [ ] Sign in with your own account and approve access if asked.
4. [ ] You return to the RAiD app and are signed in, with no error message.
5. [ ] The account button at the top right shows your initials, or your name.
6. [ ] Open the account menu and check your **first name and last name** are correct. They
   must not show an ORCID iD, a numeric ID or an email address in their place.
7. [ ] Sign out, then sign in again with the same provider. You land signed in again, with
   no "account already exists" or profile-review screen.

### Provider-specific checks

- **ORCID:** the first name and last name come from your ORCID record. The ORCID iD must
  **not** appear as your first name. This is the problem described in
  [orcid-identity-provider.md](orcid-identity-provider.md).
- **AAF:** institutions do not always release a name or email. If the app shows only a
  generic account icon, record which institution you used and the result, and ask a
  developer whether that is expected for that institution.
- **Google:** the name comes from your Google account.

## Service point access

A new user has no service point until an administrator approves them, so a first-time
sign-in normally shows a message asking you to request access to a service point. Check:

- [ ] The message shows, and you can request access, if your account is new.
- [ ] If your account already has a service point, you reach the RAiD list as normal.

## Record the result

For each provider, record: pass or fail, the environment and version, the date, and the
step number that failed. Do not record account passwords or tokens.

| Provider | Environment | Version | Date | Result | Failed step and notes |
|----------|-------------|---------|------|--------|-----------------------|
| Google | | | | | |
| AAF | | | | | |
| ORCID | | | | | |

## If something fails

1. Retry once in a new private window, to rule out a stale session.
2. Check the provider's own status and your account (for example a locked account or an
   ORCID name set to private).
3. Report it to the RAiD development team with the provider, environment, version, the step
   number and a screenshot with personal details hidden.

## Notes

- **Private ORCID names.** ORCID only releases a name that is set to public. If the name is
  private, the app cannot fill in your first and last name. This is a record setting, not a
  fault in RAiD.
- **Unlinked accounts.** If a user already exists with the same details through another
  provider, Keycloak may ask them to sign in with the original provider to link the
  accounts. This is expected. See [login-page-configuration.md](login-page-configuration.md).
- **Why only real accounts.** Do not create dummy Google or ORCID accounts for this check.
  The providers may block them, and doing so can breach their terms.
