# RAID-1116: ORCID docs after the central integration was retired

## What changed and why

raid.org's central ORCID integration (`orcid.raid.org`, `orcid.demo.raid.org`) was
retired in demo and prod on 2026-12-10. Two documents still described it as the
service agencies use:

- `api-svc/doc/orcid-integration.md` described the central design: raid.org
  hosting the Lambdas, issuing API keys, and patching agencies' RAiDs. It now
  says each agency runs its own ORCID updater, describes the API's one call to it
  (`POST /raid-changes`), and links to the architecture page, settings and ADR.
- `doc/reference/deployment-configuration.md`:
  - The ORCID integration section said raid.org runs it for all agencies and that
    agencies register with raid.org. It now points to the agency's own updater and
    its README.
  - It said the API looks up contributor statuses from the integration host. The
    API no longer does; statuses come from its own database and only the updater
    changes them.
  - The startup log examples now match the code, with a placeholder host.
  - The RAiD AU demo worked example now shows the integration disabled, as it is
    deployed.
  - The settings table now gives the real `api-key` default (empty) and the
    `raid-changes.uri` property, in place of `raid-listener.uri` and
    `/raid-update`, which no longer exist.

Not changed: dated records in `documentation/` and
`api-svc/doc/orcid-integration-client-stub.md`, which record past work.

No code changed, so there are no tests.

## Links

- Story: [RAID-978](https://ardc.atlassian.net/browse/RAID-978)
- Sub-task: [RAID-1116](https://ardc.atlassian.net/browse/RAID-1116)
- PR: see the RAID-1116 pull request into `feature/RAID-978`
