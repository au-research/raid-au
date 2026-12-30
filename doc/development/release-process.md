# Release process

This page describes how a RAiD AU release moves from `main` to production, and
what the person running the release does at each step.

## Overview

The `Build-Push-Deploy-V2` CodePipeline in the `raido-root` AWS account
releases the API, IAM (Keycloak), SSO (SATOSA) and the agency app UI. Every
merge to `main` starts a run. The run deploys to each environment in turn:

```
test -> demo -> stage -> prod
```

Two stages need a manual approval: **Approve Stage** (before stage) and
**Approve Prod** (before prod).

Images are built once, then re-tagged for each environment:

```
commit SHA (test, demo) -> X.Y.Z-RCNN (stage) -> X.Y.Z (prod)
```

Versions follow SemVer. The pipeline variable `RELEASE_TYPE` (`major`,
`minor` or `patch`, default `patch`) decides the next version. The SSM
parameter `CurrentVersion` in `raido-root` is the source of truth for the
version in production. Git can hold stale RC tags from abandoned runs.

## 1. Update the changelog

Through development, add an entry to `changelog.md` when a change is likely to
go to production in the next release.

When ready to release:

* Add a `# X.Y.Z` heading for the release above the entries it covers.
* Move any entry that is not in this release (moved to a feature branch, or
  reverted) back under a "Not released" heading at the top.
* Note any action a Registration Agency must take, such as a new required
  environment variable or configuration change, in the entry itself. The
  Slack announcement (step 6) repeats these actions.
* Open a PR for the changelog. It needs a reviewer's approval.

## 2. Start the run with the right release type

A merge to `main` starts a run with `RELEASE_TYPE=patch`. For a minor or major
release, stop that run (`stop-pipeline-execution --abandon`) and start a new
one with `--variables name=RELEASE_TYPE,value=minor`.

Before approving stage, confirm the run's release type matches the changelog
heading:

```
aws codepipeline get-pipeline-execution --pipeline-name Build-Push-Deploy-V2 \
  --pipeline-execution-id <id> --query pipelineExecution.variables
```

## 3. Verify test and demo, then approve stage

A green pipeline proves the deploys succeeded, not that the system behaves.
Before approving stage, mint and update a RAiD in test and demo, then check
the DataCite state of the DOI.

## 4. Verify stage, then approve prod

Repeat the mint and update checks in stage. Confirm the `X.Y.Z-RCNN` tag
exists, then approve prod.

## 5. Verify production

After **Save Version** completes:

* Confirm each ECS service in prod has `runningCount` equal to `desiredCount`,
  rollout state `COMPLETED`, and an image tagged with the release.
* Run read-only checks against the prod API, for example `GET /raid/` and
  `GET /service-point/public`. Do not mint in prod as a check: a mint
  registers a permanent DOI.
* Confirm the `X.Y.Z` git tag exists and `CurrentVersion` shows `X.Y.Z`.

## 6. Announce the release in #raid-ra-tech

Once production is verified, post a message to `#raid-ra-tech` in the
raid.org Slack workspace. This keeps Registration Agency technical contacts
informed of every production release, including patch releases.

The person who ran the release posts the message by hand. Post only after
step 5 passes, so the announcement never describes a release that was rolled
back.

The message must include:

* the version number
* a link to the release notes: the changelog at the release tag
* the action each Registration Agency must take, or "None" if there is none
  (for example a new required environment variable, a configuration change,
  or a change to a stable API endpoint)

Template:

```
RAiD AU X.Y.Z is now in production.

Release notes: https://github.com/au-research/raid-au/blob/X.Y.Z/changelog.md

Action required by Registration Agencies: None.
```

When an action is required, replace "None." with a short list, one line per
action, and name the setting or endpoint. Keep the detail in the changelog
and refer to it.

If a release is rolled back after the announcement, post a follow-up in the
same thread that names the version now in production.

## 7. Close out

* Update the JIRA tickets in the release.
* Write a completion document in `documentation/`.
