### Use the ANZSRC concept scheme URI as the canonical subject `schemaUri`

* Status: proposed
* Who: decided by RL (2026-12-31), proposed for review by ML
* When: 2026-12-31
* Related: RAID-126 (task), RAID-52 (parent), prod-only migration
  `V41.1__fix_anzsrc_for_subject_schema_uri.sql`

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

The API's own data does not match any of these. In `subject_type_schema`
as built by the shared migrations:

| id | uri | status | subject types |
|---|---|---|---|
| 1 | `https://linked.data.gov.au/def/anzsrc-for/2020/` (trailing slash; prod V41.1 removed it in prod only) | inactive | FoR |
| 2 | `https://id.loc.gov/authorities/subject.html` | active | FoR (seeded by V37 in error) |
| 3 | `https://vocabs.ardc.edu.au/viewById/316` | active | FoR |
| 4 | `https://vocabs.ardc.edu.au/viewById/317` | active | SEO |

This causes three faults:

* `SubjectValidator` accepts only active schemas, so the `linked.data.gov.au`
  values pass the enum and are then rejected with "must be
  https://vocabs.ardc.edu.au/viewById/316".
* Reading a RAiD returns whichever schema its stored subject points to,
  including the inactive one.
* The Library of Congress schema holds FoR codes, so a LoC `schemaUri`
  with an FoR `id` would be stored as valid (the enum currently stops
  this from being reachable).

# Decision

1. The canonical subject `schemaUri` for ANZSRC 2020 is the concept scheme
   URI, without a trailing slash:
   * FoR: `https://linked.data.gov.au/def/anzsrc-for/2020`
   * SEO: `https://linked.data.gov.au/def/anzsrc-seo/2020`
2. The API keeps accepting `https://vocabs.ardc.edu.au/viewById/316` and
   `/317` on create and update, because the standard lists `/316`. It
   treats them as aliases: the subject is stored against the canonical
   schema and responses return the canonical URI.
3. Subject `id` values stay as ANZSRC concept URIs under the same base,
   for example `https://linked.data.gov.au/def/anzsrc-for/2020/430106`.
4. Every value the enum allows is valid in the validator, and no value the
   validator allows is missing from the enum.
5. The Library of Congress schema is made inactive and the FoR codes
   wrongly seeded under it are removed. Supporting LoC subject headings is
   a separate piece of work, if it is ever needed.
6. RAiD AU asks the maintainers of the RAiD metadata standard to adopt the
   concept scheme URIs, list SEO, clarify the expected `subject.id` form and
   restore the 404 list.

# Consequences

Good:

* The `schemaUri` identifies the classification itself, as published by
  its maintainer, and is the namespace of the subject `id` values.
* Clients sending either form succeed, so no current integration breaks
  on write.
* All environments share one set of schema rows, removing the prod-only
  V41.1 divergence.

Costs and risks:

* A client that sends `/316` gets back the `linked.data.gov.au` URI. This
  changes what a stable endpoint returns, although both values are already
  in the published enum. A client that compares what it sent with what it
  reads back will see a difference.
* Stored RAiDs whose subjects use `/316` or `/317` change form. The
  migration that rewrites stored metadata must decide whether that counts
  as a new RAiD version, since every metadata change normally does.

Prod data (backup of 2026-09-28, 772 subjects on 478 RAiDs):

| Schema | Subjects | RAiDs |
|---|---|---|
| 1 `linked.data.gov.au/def/anzsrc-for/2020` (inactive) | 380 | 327 |
| 2 Library of Congress | 0 | 0 |
| 3 `viewById/316` | 389 | 150 |
| 4 `viewById/317` | 3 | 1 |

Most prod RAiDs with FoR subjects already use the canonical URI, but it
sits on an inactive schema, which is the fault RAID-126 was raised for.
About 151 RAiDs would change form. The Library of Congress schema has no
subjects, so making it inactive and removing its FoR codes affects no
stored RAiD.
* Until the standard changes, RAiD AU emits a `schemaUri` the published
  standard does not list. Other agencies harvesting RAiD AU records must
  accept it.

[ardc]: https://documentation.ardc.edu.au/rva/anzsrc-2020
[std]: https://metadata.raid.org/en/v1.6.3/extended/subjects.html
