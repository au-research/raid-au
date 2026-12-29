# Proposal: ORCID returns researchers to the updater, not the app

- Status: draft, awaiting approval. No tickets have been created.
- Raised while answering questions on: [RAID-977](https://ardc.atlassian.net/browse/RAID-977) (app: contributor email and researcher pages)
- Affects: [RAID-976](https://ardc.atlassian.net/browse/RAID-976) (updater contract), [RAID-977](https://ardc.atlassian.net/browse/RAID-977) phase 3, the ADR `doc/adr/2026-10-23_per-ra-orcid-updater.md`
- Date: 2026-12-29

All references to the updater are to `feature/RAID-976`, which holds the current contract (`orcid-updater/idl/orcid-updater-openapi-3.1.yaml`). Main has an older one.

## 1. Problem

A branch environment's app (`https://app-<branch>.test.raid.org.au`) cannot run the researcher flow against the shared test updater. Everything the updater does in the browser flow comes from one setting, `appBaseUrl` (`OrcidUpdaterProperties`):

1. **Browser calls.** Only that origin may call the updater from a browser (`SecurityConfig.appCorsConfiguration`). A branch app's `POST /invitations` is blocked by the browser.
2. **Invitation links.** The email link is `appBaseUrl + /invitations/{token}` (`InvitationSendService`), so the researcher lands on the test app, not the branch.
3. **ORCID's redirect URI.** The updater sends ORCID `appBaseUrl + /orcid/callback` (`OrcidOAuthClient.redirectUri`). ORCID accepts only redirect URIs registered on its client.

Points 1 and 2 are our configuration. Point 3 is not:

- The researcher's ORCID sign-in does not go through Keycloak. The updater runs ORCID's three-legged OAuth itself, because it needs ORCID's own token (`/read-limited /activities/update`) to write to the record. The branch pipeline's Keycloak step (`branch-keycloak-config-project.ts` in raido-v2-aws-private), which adds each branch's redirect URI to the `raid-api` client, does not help.
- ORCID's member client redirect URIs, sandbox included, are changed by ORCID Support on request. We know of no API for it.
- ORCID requires each subdomain to be registered separately ([ORCID FAQ: redirect URIs](https://info.orcid.org/ufaqs/how-do-redirect-uris-work/)). Every branch would need its own Support request.

This is why branch environments lost their own updaters ([RAID-1062](https://ardc.atlassian.net/browse/RAID-1062), superseded ADR `doc/adr/2026-10-30_branch-orcid-updater.md` in raido-v2-aws-private).

A second, known problem has the same root: the app's `/orcid/callback` page needs an app login, and the login redirect drops ORCID's `code` and `state` (seen on 26 November and 7 December, RAID-976).

## 2. Proposal

Register the **updater's** own address as ORCID's redirect URI, and have the updater send the browser on to the app that started the sign-in.

### Sign-in flow

| Step | Today | Proposed |
|---|---|---|
| 1. Start | App calls `POST /invitations/{token}/authentications`. Updater returns ORCID's authorisation URL with `redirect_uri=<app>/orcid/callback`. | Same call. The updater also records the app's origin with the OAuth state, checked against the allowed origins (below). `redirect_uri` is `https://<updater host>/orcid/callback`. |
| 2. Return from ORCID | ORCID sends the browser to the app's `/orcid/callback` with `code` and `state`. | ORCID sends the browser to the updater's `GET /orcid/callback`. The updater does what `POST /authentications` does today: matches the state, exchanges the code at ORCID, stores the token, sets the status. |
| 3. Result | App posts `code` and `state` to `POST /authentications`, shows the result. | Updater redirects (303) to `<recorded app origin>/orcid/result?result=<id>`. The app reads the result with `GET /authentications/{id}` and shows it. |

Details:

- **Result handle.** `<id>` is a new random value, not the OAuth state. It can be read once, within 10 minutes, and returns today's `AuthenticationResult`. No ORCID iD, code or token goes in the URL.
- **Outcomes.** Today's AUTHENTICATED and DECLINED, plus FAILED for what is now a 502 `ORCID_SIGN_IN_FAILED`. A failure becomes a result the app shows, not an error the app has to catch.
- **Unknown or expired state.** The updater cannot tell which app to return to, so it redirects to the default app (`appBaseUrl`) with `outcome=INVALID` and no handle.
- **No open redirect.** The browser only ever goes to the origin recorded at step 1, and that origin must be allowed. Nothing in ORCID's request to the updater can change it.
- **The updater still serves no pages.** `GET /orcid/callback` only redirects.
- **Token exchange.** The updater sends ORCID the same `redirect_uri` at the exchange as at step 1, as OAuth requires. It does this already.

### Allowed app origins

Replace the single origin with a list of exact origins plus optional patterns:

- Prod, stage and demo: one exact origin, as today.
- Test: `https://app.test.raid.org.au` plus the pattern `https://app-*.test.raid.org.au`.
- `appBaseUrl` stays, as the default app for invitation links and the INVALID case.

A pattern needs no step in the branch pipeline and no updater redeploy for each branch. Spring's `CorsConfiguration.setAllowedOriginPatterns` supports it. An exact list updated per branch would need the updater's configuration changed and the service redeployed each time.

### Invitation links

`POST /invitations` comes from the minter's browser, so its `Origin` header names the app. The updater records that origin with the invitation, after checking it is allowed, and builds the email link from it. A branch's invitation then opens the branch's `/invitations/{token}` page. With no `Origin` header (not a browser), it uses `appBaseUrl`.

### ORCID registrations

One redirect URI per updater, which never changes:

| ORCID client | Redirect URI to register | When |
|---|---|---|
| Sandbox `APP-FEHGO5QC2193KARU` | `https://orcid-updater.test.raid.org.au/orcid/callback` and demo's equivalent | Before the change reaches test |
| Prod `APP-HKYNSVVHP8W0G6OB` | `https://orcid-updater.<prod zone>/orcid/callback` | With the prod updater ([RAID-1114](https://ardc.atlassian.net/browse/RAID-1114)) |

The app callback URIs already registered, or requested on 29 December for prod, can be removed after the change ships. Each other registration agency (SURF, RAiD US) still registers one URI for its own updater, so this asks no more of them than today. The updater README's redirect URI instructions change.

## 3. What changes

| Where | Change |
|---|---|
| Updater | New `GET /orcid/callback` (no credential; redirects). New `GET /authentications/{id}`. `POST /authentications` removed. Allowed origins and patterns replace the single origin for CORS. Invitation and sign-in record the app origin. `redirectUri()` uses the updater's own base URL (new setting). |
| Updater contract | The endpoints above; FAILED and INVALID outcomes; 502 `ORCID_SIGN_IN_FAILED` removed. |
| App (RAID-977 phase 3) | `/orcid/callback` becomes `/orcid/result`: reads `?result=`, calls `GET /authentications/{id}`, needs no login. Keycloak start-up no longer has to ignore ORCID's `code` and `state`, a risk Abdul raised on 23 December. |
| CDK (raido-v2-aws-private) | Updater settings: its own base URL; test's allowed origin pattern. |
| ADR 2026-10-23 | Amend "Researcher pages belong to the app; the updater is API only": the updater also serves one redirect endpoint, still no pages. |

## 4. Not verified

- No part of this has been built or tested. That ORCID accepts a `redirect_uri` on a different host from the app follows from its rules (any registered URI), but has not been tried.
- Whether the sandbox client can hold the extra URIs, and how quickly ORCID Support acts (the 14 December request took under a day for sandbox).
- ORCID's community forum mentions stricter domain matching ahead. A fixed updater URI is unaffected either way.

## 5. Decisions needed

1. Agree the design and the ADR amendment (Matthias, Rob).
2. Pattern for test origins, or an exact list per branch (recommended: pattern).
3. Timing: before RAID-977 phase 3 builds the callback page, so the app builds `/orcid/result` once.

## 6. Draft tickets

Not created. Each needs approval of its exact text first.

**Ticket A (Task, epic RAID-974): ORCID returns researchers to the updater, which sends them on to the app**

> The updater registers its own `/orcid/callback` as ORCID's redirect URI, exchanges the code there, and redirects the browser to the app that started the sign-in with a single-use result handle. The app reads the result with `GET /authentications/{id}`. Allowed app origins (exact, plus patterns) replace the single app origin. Invitation links use the origin of the app that registered the invitation. Proposal: `doc/proposals/2026-12-29_orcid-updater-callback.md`.
>
> Acceptance:
> - A branch app on `app-<branch>.test.raid.org.au` can register an invitation with the test updater, and its link opens the branch's invitation page.
> - Signing in at ORCID returns the researcher to the app that started it, with no ORCID code, token or iD in the app URL.
> - An origin that is not allowed is refused for browser calls and never used as a redirect target.
> - An unknown or expired state redirects to the default app with outcome INVALID.
> - Contract, README and ADR updated.

**Ticket B (Task, epic RAID-974): Register the updaters' ORCID redirect URIs and set their app origins**

> Ask ORCID Support to add the test and demo updaters' `/orcid/callback` to the sandbox client before Ticket A reaches test, and the prod updater's with RAID-1114. Set the updater's own base URL in CDK for each environment, and test's allowed origin pattern `https://app-*.test.raid.org.au`. Remove the app callback URIs from both clients once Ticket A is in prod.
