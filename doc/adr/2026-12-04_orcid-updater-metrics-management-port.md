### The ORCID updater publishes Prometheus metrics on an optional separate management port

* Status: proposed
* Who: proposed by RL
* When: 2026-12-04
* Related: RAID-1093 (story), RAID-1103 (this change), RAID-1104 (background work gauges),
  RAID-1094 (RAiD AU alarms),
  [invitation send failures and alerts](2026-12-02_invitation-send-failures-and-alerts.md),
  [per-RA ORCID updater ADR](2026-10-23_per-ra-orcid-updater.md)


# Context

The updater records Micrometer meters for invitation sends, the
consecutive-failure run and iD replacements, but exposes only health. RAs
can alert on health or the error log, but can't graph rates or alert on a
meter.

Each RA runs its own updater, and most aren't on AWS, so the answer can't be
a cloud provider's agent or API. Prometheus's text format is read by
Prometheus, Grafana Agent and Alloy, Datadog, New Relic and the CloudWatch
agent, so one endpoint serves every RA.

The updater's public port is reached from researchers' browsers through the
RAiD app. Metrics show traffic and failure rates, which nobody outside the
RA needs, and the updater has no operator credential that a scraper could
use.

The RAiD AU deployment checks health on `/actuator/health` on port 8090, in
the container and on the load balancer's target group.


# Decision

* Add `micrometer-registry-prometheus` (version from the Spring Boot BOM)
  and expose the `prometheus` actuator endpoint.
* Serve it only on a separate management port, `management.server.port`,
  set by `ORCID_UPDATER_MANAGEMENT_PORT`. The port has no credential: the
  RA keeps it off the internet, as for its database.
* The setting is optional. Unset, the actuator shares port 8090 as before,
  and a security filter chain refuses `/actuator/prometheus` there (401, or
  403 with a Keycloak token). Existing deployments don't change.
* Set, Spring Boot moves every actuator endpoint to that port, health
  included. So the probes are also served on port 8090 at `/livez` and
  `/readyz` (`management.endpoint.health.probes.add-additional-paths`),
  whether or not the port is set. The README now tells RAs to probe those.
* A new first security chain matches requests that arrived on the
  management port and permits them. It learns the port from the management
  server's `WebServerInitializedEvent`, so a random port works in tests, and
  matches nothing when there is no separate port.
* Every counter outcome is registered at zero on startup, so an alert rule
  has a series before the first event.

* Background work (RAID-1104) adds gauges `orcid.updater.work.failed{kind}`,
  `orcid.updater.work.overdue{kind}` and `orcid.updater.orcid.write.failed`,
  and the counter `orcid.updater.work.poll.failures`.
  * The gauges run a count query on the database each time they are
    scraped. They are not refreshed on a schedule: the worker runs on
    Spring's single scheduler thread, so a scheduled refresh would stop
    when the worker hangs, and the overdue gauge would read zero exactly
    when it matters.
  * A gauge that can't read the database reports NaN, so a scrape shows no
    data rather than a reassuring zero.
  * Overdue means due more than `ORCID_UPDATER_WORK_OVERDUE_AFTER`
    (default 10 minutes) ago and not held by any instance, the same
    condition under which `claimDue` would take the item.
  * The poll loop moved from `WorkScheduler` into `WorkProcessor.poll()`,
    so the failure counter exists whether or not the scheduler runs.


# Consequences

* RAs that want metrics set one variable and a scrape job. RAs that don't
  change nothing.
* An RA that sets the port and keeps a health check on `/actuator/health`
  on port 8090 gets 404 and its instances marked unhealthy. The README
  says to move probes to `/livez` and `/readyz` first. For RAiD AU this is
  part of RAID-1094: change the container and target group checks before
  setting the port.
* Anyone who can reach the management port can read the metrics and
  health. No metric or tag holds an ORCID iD, email address or token
  (checked by an integration test), but rates are still operational
  information.
* Counters are per instance; the consecutive-failures gauge is read from
  the database, so every instance reports the same value. Alert rules sum
  the counters and take the maximum of the gauge.
* Each scrape runs nine small count queries (two per work kind, and one
  for ORCID entries). The `work_item` table holds only pending and failed
  items; `orcid_entry` has one row per contributor and RAiD and has no
  index on `failure`, which is fine at a scrape every 15 to 60 seconds.
* The iD replacement outcome tags are upper case (`REPLACED`), unlike the
  send outcomes (`sent`). They are kept as they are in this change.


# Alternatives considered

* **Metrics on the public port behind a credential** (the API key, or a
  Keycloak role). Rejected: scrapers handle bearer tokens poorly, the API
  key belongs to the RAiD API, and a mistake in the chain would publish
  metrics to the internet.
* **A second connector on the same application context**, keeping
  `/actuator/health` on port 8090. Rejected: non-standard, and every API
  path would also answer on the metrics port.
* **Push to an OTLP or CloudWatch endpoint.** Rejected for now: it needs a
  collector or AWS for every RA. Spring Boot can add an OTLP registry later
  without changing the meters.
