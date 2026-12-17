# RAID-1130: Pin the Paketo builder to keep the health-check JRE path

- JIRA: [RAID-1130](https://ardc.atlassian.net/browse/RAID-1130) (Bug, no parent)
- PR: [au-research/raid-au#851](https://github.com/au-research/raid-au/pull/851)

## What happened

On 17 December 2026 the demo and test APIs returned 503, and both ORCID updaters were
also down. Every image built since 15 December 2026 started normally but failed its ECS
container health check, and the deployment circuit breaker stopped each rollout. The last
healthy task (image `b58c4f54`) kept serving until it stopped at 01:50 AEDT on
17 December. Nothing replaced it, so the services had no running tasks.

## Cause

`bootBuildImage` did not set a builder, so it used `builder-jammy-java-tiny:latest`.
Builder `0.1.124` (14 December 2026) upgraded `paketo-buildpacks/bellsoft-liberica` from
11.10.6 to 12.2.0, which moved the Java runtime:

| bellsoft-liberica | JRE location |
| --- | --- |
| 11.10.6 | `/layers/paketo-buildpacks_bellsoft-liberica/jre/` |
| 12.2.0 | `/layers/paketo-buildpacks_bellsoft-liberica/jre-bellsoft-liberica/` |

The container health check, defined in raido-v2-aws-private
(`registration-authority/cdk/lib/raid/construct/ecs/api-service.ts`), runs
`/layers/paketo-buildpacks_bellsoft-liberica/jre/bin/java -classpath /opt Status <url>`.
That binary no longer existed. No application code changed between the last good image
and the first bad one.

## What changed

- `api-svc/raid-api/build.gradle` and `orcid-updater/build.gradle` pin
  `paketobuildpacks/builder-jammy-java-tiny:0.1.123`, the last builder with
  bellsoft-liberica 11.10.6.
- A new `verifyHealthCheckJre` task runs the health check's exact `java` binary in the
  built image. `buildDocker`, which both the main and branch pipelines run, depends on it,
  so a layout change now fails the build instead of the deployment.

## Restoration

Before the fix, `api-v2-service` and `orcid-updater-service` in demo and test were
pointed back at their last good task definitions (demo API `:543`, test API `:1140`,
image `b58c4f54`). The first pipeline deploy after this PR merges replaces them.

## Follow-up

Pinning the builder means Java runtime updates now need a deliberate builder upgrade. To
let the builder move again, make the container health check independent of the
buildpack's internal layout.
