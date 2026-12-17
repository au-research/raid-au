# RAID-1133: Container health check independent of the buildpack layout

## Tickets

- [RAID-1133](https://ardc.atlassian.net/browse/RAID-1133): this task
- [RAID-1130](https://ardc.atlassian.net/browse/RAID-1130): the builder pin this follows up

## Pull requests

- [au-research/raido-v2-aws-private#98](https://github.com/au-research/raido-v2-aws-private/pull/98): health check command (deploy first)
- [au-research/raid-au#852](https://github.com/au-research/raid-au/pull/852): builder upgrade and build guard (merge after #98 is deployed everywhere)

## What changed and why

The ECS container health check ran `/layers/paketo-buildpacks_bellsoft-liberica/jre/bin/java`.
That path is internal to the Paketo buildpack. bellsoft-liberica 12.x renamed `jre/` to
`jre-bellsoft-liberica/`, which took demo and test down on 17 December 2026. RAID-1130 pinned the
builder to 0.1.123 to keep the old path.

The check now runs `/cnb/lifecycle/launcher -- java -classpath /opt Status <url>`. The launcher
puts the JRE on `PATH` whatever the layer is called. The `--` makes the launcher exec `java`
directly; without it, the launcher wraps the command in `bash`, which the tiny image does not have.

- raido-v2-aws-private: the command lives in `construct/ecs/status-health-check.ts` in both CDK
  apps and is used by the API, branch API, ORCID updater and agency API task definitions.
- raid-au: the builder is pinned to the current 0.1.127. `verifyHealthCheckJre` is replaced by
  `verifyHealthCheck` (`buildSrc`, `au.raid.org.docker.VerifyHealthCheckTask`), which runs the
  health check command in the final image after `buildDocker`.

## Options considered

1. Drop the container check and rely on the ALB target group check. Workable, since every service
   has one, but it changes how deployments judge task health everywhere.
2. Run the check through the buildpack launcher. Chosen.
3. Ship a static health-check binary. Adds a build toolchain for no gain over option 2.

## Evidence

Measured locally with `docker exec` into a running 700 MB container, against a 200 endpoint:

| Image | Old hard-coded path | Launcher command | Committed memory |
|---|---|---|---|
| Builder 0.1.123 (`jre/`) | passes | passes, about 115 ms | about 37 MB |
| Current builder (`jre-bellsoft-liberica/`) | not found | passes, about 115 ms | about 37 MB |
| Prod's running API image (`raid-api:3abd8a5c`) | passes | passes | about 36 MB |

## Rollout order

1. Merge and deploy raido-v2-aws-private#98 to test, demo, stage and prod. It works with every
   image currently deployed.
2. Merge raid-au#852. Its images fail the old hard-coded check, so it must not deploy before step 1.

## Found along the way

The committed `Status.class` was compiled from an older `Status.java` that checks the response code
with `assert`. Assertions are off by default, so the check fails only when the connection fails,
never on a non-200 response. Raised separately, because fixing it changes runtime behaviour.
