# RAID-1061: Slack announcement step in the release process

## What changed

* `doc/development/release-process.md` is now the full production release
  checklist. Before this change it was a stale note about the changelog only.
  The real checklist existed only outside the repository.
* New step 6: once production is verified, the person who ran the release
  posts to `#raid-ra-tech` on the raid.org Slack workspace.
* Minimum message content: the version, a link to `changelog.md` at the
  release tag, and the action each Registration Agency must take ("None" if
  there is none). The doc includes a template and a rollback follow-up.
* Step 1 now asks for Registration Agency actions to be recorded in the
  changelog entry, so the announcement can take them from there.

## Why

Registration Agency technical contacts had no regular notice of production
releases.

## Decisions

* **Manual, not automated.** The "action required" line needs judgement, and
  a manual post needs no Slack webhook secret or pipeline change. If the step
  is often missed, automation in `Build-Push-Deploy-V2` (raido-v2-aws-private)
  is the next option.
* **Public doc.** The procedure lives in the public repo. AWS account IDs and
  test credentials are left out.

## Verification

Documentation only. The ticket's verification is the first post after the
next production release.

## Links

* JIRA: [RAID-1061](https://ardc.atlassian.net/browse/RAID-1061) (parent epic
  [RAID-222](https://ardc.atlassian.net/browse/RAID-222))
* PR: https://github.com/au-research/raid-au/pull/841
