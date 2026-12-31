-- Make the ANZSRC 2020 concept scheme URIs valid subject schemaUri values, alongside the
-- vocabs.ardc.edu.au viewById forms, and stop the Library of Congress schema accepting FoR codes.
-- See doc/adr/2026-12-31_subject-schema-uri-is-the-anzsrc-concept-scheme-uri.md.
--
-- Every statement is idempotent. Prod already has the no-slash FoR URI (prod-only V41.1).
-- Old application code keeps working against this data: it validates against active rows only,
-- so it simply starts accepting the new values too.

-- 1. FoR concept scheme: canonical (no trailing slash), active, with the prefix the validator
--    checks subject ids against. Its subject_type rows already exist (seeded under this schema
--    before V29). Prod RAiDs already reference it.
update api_svc.subject_type_schema
set uri = 'https://linked.data.gov.au/def/anzsrc-for/2020'
where uri = 'https://linked.data.gov.au/def/anzsrc-for/2020/'
  and not exists (select 1
                  from api_svc.subject_type_schema
                  where uri = 'https://linked.data.gov.au/def/anzsrc-for/2020');

update api_svc.subject_type_schema
set status         = 'active',
    id_starts_with = 'https://linked.data.gov.au/def/anzsrc-for/2020/'
where uri = 'https://linked.data.gov.au/def/anzsrc-for/2020';

-- 2. SEO concept scheme: new active schema with the same codes as viewById/317.
insert into api_svc.subject_type_schema (uri, status, id_starts_with)
select 'https://linked.data.gov.au/def/anzsrc-seo/2020', 'active', 'https://linked.data.gov.au/def/anzsrc-seo/2020/'
where not exists (select 1
                  from api_svc.subject_type_schema
                  where uri = 'https://linked.data.gov.au/def/anzsrc-seo/2020');

insert into api_svc.subject_type (id, name, description, note, schema_id)
select st.id, st.name, st.description, st.note, seo.id
from api_svc.subject_type st
         join api_svc.subject_type_schema viewer on viewer.id = st.schema_id
         cross join (select id
                     from api_svc.subject_type_schema
                     where uri = 'https://linked.data.gov.au/def/anzsrc-seo/2020') seo
where viewer.uri = 'https://vocabs.ardc.edu.au/viewById/317'
on conflict (id, schema_id) do nothing;

-- 3. Library of Congress: V37 seeded it with the FoR codes and the FoR id prefix in error.
--    It holds no Library of Congress headings, so it cannot work as that vocabulary: make it
--    inactive and remove the FoR codes no RAiD uses (none did in prod at 2026-09-28).
update api_svc.subject_type_schema
set status         = 'inactive',
    id_starts_with = null
where uri = 'https://id.loc.gov/authorities/subject.html';

delete
from api_svc.subject_type st
    using api_svc.subject_type_schema loc
where st.schema_id = loc.id
  and loc.uri = 'https://id.loc.gov/authorities/subject.html'
  and not exists (select 1
                  from api_svc.raid_subject rs
                  where rs.subject_type_id = st.id
                    and rs.subject_type_schema_id = st.schema_id);
