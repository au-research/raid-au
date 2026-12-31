### The web app configuration changes shape without anyone editing a file by hand

* Status: proposed
* Who: proposed by AS
* When: 2026-12-31
* Related: RAID-1070 (this spike), RAID-940 (delivering app-config.json to
  every environment), RAID-623 (UI version number), RAID-1041 (how agencies
  configure the app), RAID-1065 (theme-driven branding), RAID-941 (on-screen
  configuration banner), RAID-1109 and RAID-1143 (landing build copies the
  environment's file)


# Context

The web app reads its configuration from `/app-config.json` at run time. The
project requires that a release needs no manual migration. Today nothing meets
that requirement for this file:

* The web app build removes `dist/app-config.json` (`exclude-app-config` in
  `vite.config.ts`). Both Deploy-Ui projects in `raido-v2-aws-private` sync with
  `--exclude app-config.json`, so neither creates or updates the file.
* Each environment's file was created by hand (Step 11 of the 2.11.0 upgrade
  guide). Only three upgrade guides exist (2.11.0, 2.18.0 and 2.20.0), and the
  last two only fetch the file as a health check. No guide tells an operator to
  change a key.
* The file has changed shape since 2.11.0: `app.orcid.helpText` and
  `app.orcid.placeholder` were added by 2.14.0, `services.orcid` was removed
  (RAID-1111), and RAID-1065 restructures the file (`theme`, `header`,
  `footer`, `organisation`) and retires `branding`.
* Agencies deploy in different ways: AWS with the same CDK as ARDC, plain
  Docker, and Kubernetes. Docker and Kubernetes mount the file read-only.
* The loader already ignores keys it does not know. A leftover
  `services.orcid` does not stop the app.

RAID-940 proposes how environment-specific values reach each environment: one
script, `render-app-config.sh`, builds the file from `RAID_*` variables over an
optional base file and checks it against the required fields. This ADR extends
that proposal to cover a file whose shape changes between releases (new,
renamed, removed or re-purposed keys). It does not change RAID-940's design for
delivery.


# Decision

## A config in an older shape must always load unchanged

Every release must load every config shape that an earlier release accepted,
until the release in which the shape is removed (see "How long an old key
works"). The app never needs a person to edit the file before it starts. This
is the rule the rest of the decision serves, and an automated test guards it.

## Rules for each kind of change

| Change | What the developer does | What an old file gets |
|---|---|---|
| New optional key | Adds the key with a built-in default. | Works, with the default. |
| New required key that the deploy can derive or default | Adds the key, a default or a derivation in the render step. | Works. |
| New required key that only the operator knows | Adds a required `RAID_*` variable. The deploy or container start fails and names it. The upgrade guide lists it. | The deploy stops before users see a broken app. |
| Renamed key | Adds the new name. The loader reads the old name too, through one legacy-key table. | Works. A "no longer used" notice names the old key. |
| Removed key | Stops reading it. | Ignored. The notice names it until the table drops it. |
| Changed type or meaning | Uses a new key name and treats the old one as a rename. A key name is never reused for a different meaning. | Works through the legacy-key table. |

## One legacy-key table

All legacy keys live in one table in the config module. Each entry records the
old key, the new key (or none), the release that deprecated it and the release
that drops it. The loader uses the table to read old keys and to report them.
The notice shows in the browser (as RAID-1065 does for `branding`) and the
render step prints the same warning at deploy or container start, so an
operator sees it outside the browser.

## How long an old key works

An old key works until the next major release after the one that deprecated
it. The table states both releases. Dropping a key is a decision recorded in the
release notes.

## One required-field list

The list of required and optional keys moves into a JSON file read by both the
TypeScript loader and the render step, as RAID-940 proposes. The browser check
and the deploy check cannot then disagree. The rules table
(`CONFIG_FIELD_RULES`) in `ConfigValidation.ts` on the RAID-1065 branch is the
starting point.

## Do not rewrite files in place

The app reads old shapes at run time and never rewrites a file. Docker and
Kubernetes mount the file read-only, so rewriting could not work there. The
render step builds a new file from a base file and variables and writes it to a
writable path. It does not edit the base file.

## An optional config version

The render step may write a `configVersion` number into the file it produces.
It is optional, and the app never needs it to load a file:

* A file without it is treated as an older shape and loads as usual.
* The app uses it only to make messages clearer, for example "this file is
  shape 1 and the app expects shape 3".
* It is never required, never compared with the app version, and never decides
  how a file is loaded. Agencies other than ARDC have no app version to compare
  with: only the authority pipeline writes `version.json`, and test and demo
  record only a commit hash there.

## Deployment styles

| Deployment | How the render step runs |
|---|---|
| AWS (ARDC and agencies using the CDK) | In Deploy-Ui, before upload. Base file: the one in the environment's bucket. Variables come from environment properties. |
| Docker | In the container entrypoint, before nginx starts. A mounted read-only file is checked only. |
| Kubernetes | In the entrypoint. A bad config stops a new pod, so old pods keep serving during a rolling update. |

Branch environments already follow this pattern in a small way: the branch
pipeline copies test's `app-config.json` and overrides `apiBaseUrl` with `jq`.

## The static site

The landing build (`raid-agency-app-static`) reads its config at build time.
RAID-1109 and RAID-1143 already copy the environment's file into the build and
fail if it is missing. What remains is to make environment values override the
committed demo file in `loadAppConfig.js` (the committed file currently wins)
and to fail the build when a required value is missing.

## What a ticket says under "No manual migrations" until this is built

Until the render step exists, a ticket that changes the config must say one of
these:

* "Backward compatible: new keys are optional with built-in defaults, and no
  existing key is renamed, removed or re-purposed." This is the default.
* Otherwise it names the one-off, backward-compatible edit made before release,
  who makes it, and that Matthias has signed it off (as for RAID-1065).

## How a change like RAID-1065 would be handled

RAID-1065 moves `branding` content to `theme`, `header` and `footer`. With this
mechanism, that is a legacy-key entry (`branding` to the new keys), and the
render step writes the new shape. RAID-1065 itself stays a once-off, as
approved, because the mechanism does not exist yet.


# Consequences

* The app must keep reading old shapes until each entry's drop release. The
  legacy-key table has to be maintained, and a developer who renames a key
  without adding an entry fails the regression test.
* Any CDK change (RAID-940 story 2) needs an explicit `cdk deploy` of the
  pipeline stack: the pipelines have `selfMutation: false` (RAID-828).
* Operator-only values cannot be invented. For those, the requirement is met as
  "no file editing, and a deploy or start that fails loudly and names the
  variable to set". This is the limit RAID-940 states.
* The render step must work without AWS. It uses POSIX shell and `jq`, which
  CodeBuild already has, and the nginx image needs `jq` added.
* The RAID-940 page needs updating: it lists `services.orcid` as required (it
  is not since RAID-1111), predates the `theme`, `header` and `footer` layout,
  and leaves its "Open decisions" section empty.


# Not verified

* Whether any agency deploys with Docker or Kubernetes today (RAID-940 task for
  Matthias).
* Which environments' buckets hold `app-config.json` today, and what each
  agency's file contains.
* That the `jq` and POSIX shell approach works inside the production nginx
  image. RAID-940 estimates about 1 MB.
* The release in which the first legacy keys would be dropped.


# Links

* RAID-940 page: https://ardc.atlassian.net/wiki/spaces/RAID/pages/2112978966
* RAID-623 page: https://ardc.atlassian.net/wiki/spaces/RAID/pages/1926103048
* RAID-1041 page: https://ardc.atlassian.net/wiki/spaces/RAID/pages/2195128338
