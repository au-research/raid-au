### Use the ANZSRC concept scheme URI as the canonical subject `schemaUri`

* Status: proposed
* Who: decided by RL (2026-12-31), proposed for review by ML
* When: 2026-12-31
* Related: RAID-126 (task), RAID-52 (parent), RAID-123 (V29),
  prod-only migration `V41.1__fix_anzsrc_for_subject_schema_uri.sql`

# Context

A RAiD subject carries a `schemaUri` naming the classification its `id`
comes from. Three sources disagree about which URI that is for the
Australian and New Zealand Standard Research Classification 2020
(ANZSRC) Fields of Research (FoR) and Socio-Economic Objectives (SEO).

| Source | FoR | SEO | Library of Congress |
|---|---|---|---|
| [ARDC ANZSRC 2020 documentation][ardc] | `https://linked.data.gov.au/def/anzsrc-for/2020` | `https://linked.data.gov.au/def/anzsrc-seo/2020` (by the same rule) | n/a |
| [RAiD metadata standard v1.6.3][std] | `https://vocabs.ardc.edu.au/viewById/316` | not listed | `https://id.loc.gov/authorities/subject.html` |
| OpenAPI `SubjectSchemaURIEnum` | both forms | both forms | not allowed |

The ARDC documentation states that "the concept scheme of each
classification is assigned a URL without the trailing slash. I.e., the
URL of the FoR concept scheme is
https://linked.data.gov.au/def/anzsrc-for/2020". It describes
`viewById/316` and `viewById/317` as where each classification "is
available as a vocabulary" in Research Vocabularies Australia: a page
for viewing the vocabulary, not its identifier.

The standard's full list of allowed values,
`https://vocabulary.raid.org/subject.schemaUri/193`, returned HTTP 404 on
2026-12-31, so it could not be checked.

The API's data matched none of these. `subject_type_schema` before V51:

| id | uri | status | subject types |
|---|---|---|---|
| 1 | `https://linked.data.gov.au/def/anzsrc-for/2020/` (prod V41.1 removed the slash in prod only) | inactive | FoR |
| 2 | `https://id.loc.gov/authorities/subject.html` | active | FoR (seeded by V37 in error) |
| 3 | `https://vocabs.ardc.edu.au/viewById/316` | active | FoR |
| 4 | `https://vocabs.ardc.edu.au/viewById/317` | active | SEO |

Prod data (backup of 2026-09-28, 772 subjects on 478 RAiDs):

| Schema | Subjects | RAiDs |
|---|---|---|
| 1 FoR concept scheme (inactive) | 380 | 327 |
| 2 Library of Congress | 0 | 0 |
| 3 `viewById/316` | 389 | 150 |
| 4 `viewById/317` | 3 | 1 |

Faults this caused:

* `SubjectValidator` accepts only active schemas, so the `linked.data.gov.au`
  values passed the enum and were then rejected. Only `/316` and `/317`
  could be written.
* 327 prod RAiDs returned the inactive FoR schema on read, and resending
  their subjects unchanged on update would fail validation.
* The Library of Congress schema held FoR codes.
* An active schema without an `id_starts_with` made the validator throw
  (HTTP 500) instead of returning a validation failure.

Precedent: V29 (RAID-123, April 2024, part of the first production
release) made the previous schema inactive for almost every vocabulary in
one step, with no deprecation period, notice or data migration. It left
the inactive FoR schema that RAID-126 was raised for. The 2.10.x typed
enums (RAID-461) later rejected values still held in prod's cached
metadata and caused HTTP 500s, repaired by V41.1. Both show the cost of
narrowing accepted values while data and clients still use the old ones.

# Decision

1. The canonical subject `schemaUri` for ANZSRC 2020 is the concept scheme
   URI, without a trailing slash:
   * FoR: `https://linked.data.gov.au/def/anzsrc-for/2020`
   * SEO: `https://linked.data.gov.au/def/anzsrc-seo/2020`
2. The move happens in three phases, so no client breaks without notice:
   1. **Groundwork (RAID-126).** Both forms are accepted and stored as
      sent; nothing is rewritten. V51 makes the FoR concept scheme active
      with its id prefix, adds an active SEO concept scheme with the SEO
      codes, makes Library of Congress inactive and removes the FoR codes
      seeded under it. The validator fails closed on a schema without an id
      prefix and lists the accepted values in its message.
   2. **Deprecation (separate ticket).** Agree the change with the RAiD
      metadata standard maintainers, announce `/316` and `/317` as
      deprecated with a removal date, and document the canonical URIs.
   3. **Enforcement (separate ticket, versioned release).** Make `/316` and
      `/317` inactive, rewrite stored subjects and cached metadata to the
      canonical form, and remove the two values from the enum.
3. Subject `id` values stay as ANZSRC concept URIs under the concept
   scheme, for example
   `https://linked.data.gov.au/def/anzsrc-for/2020/430106`.
4. Supporting Library of Congress subject headings is separate work, if it
   is ever needed.

# Consequences

Good:

* Phase 1 changes nothing any client sees for data it already wrote: no
  value is rewritten and every previously accepted value is still
  accepted. It only adds accepted values and fixes faults.
* The 327 prod RAiDs on the FoR concept scheme can be updated again.
* Phase 3 lands one canonical form, aligned with the classification's
  publisher, after clients have had notice.

Costs and risks:

* Until phase 3, the same classification appears in two forms in stored
  data, responses and harvested records. Consumers must treat them as
  equivalent.
* Until the standard changes, RAiD AU accepts and returns a `schemaUri`
  the published standard does not list.
* Phase 3 is breaking: removing enum values and rejecting `/316` and
  `/317` needs a versioned release and the notice period from phase 2.

[ardc]: https://documentation.ardc.edu.au/rva/anzsrc-2020
[std]: https://metadata.raid.org/en/v1.6.3/extended/subjects.html
