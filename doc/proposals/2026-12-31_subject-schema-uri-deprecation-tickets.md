# Subject schemaUri: deprecation and enforcement tickets (draft)

Follow-up to RAID-126 and the ADR
[Use the ANZSRC concept scheme URI as the canonical subject `schemaUri`](../adr/2026-12-31_subject-schema-uri-is-the-anzsrc-concept-scheme-uri.md).
RAID-126 is phase 1 (groundwork). These are draft tickets for phases 2
and 3. They are not created in JIRA until their text is approved.

## Draft ticket 1: Deprecate the viewById subject schemaUri values

* Type: Task
* Parent: RAID-52
* Blocked by: RAID-126 released to prod

**Summary:** Deprecate `vocabs.ardc.edu.au/viewById/316` and `/317` as
subject `schemaUri` values

**Description:**

RAID-126 made the ANZSRC 2020 concept scheme URIs
(`https://linked.data.gov.au/def/anzsrc-for/2020` and
`https://linked.data.gov.au/def/anzsrc-seo/2020`) valid subject `schemaUri`
values alongside `https://vocabs.ardc.edu.au/viewById/316` and `/317`. The
ADR makes the concept scheme URIs canonical. This ticket gives clients
notice before the viewById values are removed.

1. Raise with the RAiD metadata standard maintainers: list the concept
   scheme URIs as the subject `schemaUri` for FoR and SEO, clarify the
   expected `subject.id` form, and restore
   `https://vocabulary.raid.org/subject.schemaUri/193` (HTTP 404 on
   2026-12-31). Record their answer on this ticket.
2. Mark `/316` and `/317` as deprecated in the OpenAPI description for
   `SubjectSchemaURIEnum`, naming the canonical replacement.
3. Set a removal date, agreed with ML, and announce it in the release
   notes and #raid-ra-tech, and to agencies that harvest RAiD AU records.
4. Update the agency app so new subjects are written with the canonical
   URIs.

**Acceptance criteria:**

* The standard maintainers' position is recorded on this ticket.
* The deprecation and removal date are published in the API description
  and the release announcement.
* The agency app writes the canonical URIs for new subjects.

## Draft ticket 2: Enforce the canonical subject schemaUri

* Type: Task
* Parent: RAID-52
* Blocked by: draft ticket 1, and the removal date passing

**Summary:** Remove `viewById/316` and `/317` as subject `schemaUri`
values and migrate stored subjects

**Description:**

After the deprecation period, make the ANZSRC concept scheme URIs the only
accepted subject `schemaUri` values for FoR and SEO. This is a breaking
change to the API and ships in a versioned release.

1. Migration: repoint `raid_subject` rows from the viewById schemas to the
   concept schemes, and rewrite `subject[].schemaUri` in `raid.metadata`
   in place (as V41.1 did). Decide and record whether this creates new
   RAiD versions; the ADR's precedent (V41.1) did not.
2. Make the viewById schemas inactive.
3. Remove the two values from `SubjectSchemaURIEnum` in the datamodel and
   regenerate the OpenAPI spec.
4. Check that RDF output and the Federation harvest carry the canonical
   form. DataCite is unaffected; subjects are not sent to DataCite.

At 2026-09-28, about 151 prod RAiDs (390 subjects) used the viewById
values. Recount before writing the migration.

**Acceptance criteria:**

* No stored subject or cached metadata uses `/316` or `/317`.
* Minting or updating with `/316` or `/317` is rejected with a validation
  message naming the canonical URI.
* Integration tests cover read, update and rejection.
