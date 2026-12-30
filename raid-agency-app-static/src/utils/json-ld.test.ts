import { describe, expect, it } from "vitest";
import { buildResearchProjectJsonLd } from "./json-ld";
import type { RaidDto } from "@/generated/raid";

const PRIMARY_TITLE_TYPE = "https://vocabulary.raid.org/title.type.schema/5";
const PRIMARY_DESCRIPTION_TYPE = "https://vocabulary.raid.org/description.type.schema/318";
const FUNDER_ORGANISATION_ROLE = "https://vocabulary.raid.org/organisation.role.schema/186";

function minimalRaid(): Partial<RaidDto> {
  return {
    identifier: {
      id: "https://raid.org/10.26259/0d7f1865",
      schemaUri: "https://raid.org",
      registrationAgency: {
        id: "https://ror.org/038sjwq14",
        schemaUri: "https://ror.org",
      },
      owner: {
        id: "https://ror.org/038sjwq14",
        schemaUri: "https://ror.org",
        servicePoint: 1,
      },
      raidAgencyUrl: "",
      license: "",
      version: 1,
    },
    date: {
      startDate: "2025-05-26",
    },
  };
}

describe("buildResearchProjectJsonLd", () => {
  it("produces correct context and type", () => {
    const result = buildResearchProjectJsonLd(minimalRaid());
    expect(result["@context"]).toBe("https://schema.org");
    expect(result["@type"]).toBe("ResearchProject");
  });

  it("sets name and headline from primary title", () => {
    const raid = minimalRaid();
    raid.title = [
      {
        text: "Researching the lived experience of First Nations Peoples",
        type: { id: PRIMARY_TITLE_TYPE, schemaUri: "" },
        startDate: "2025-01-01",
        language: { id: "eng", schemaUri: "https://www.iso.org/standard/74575.html" },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.name).toBe("Researching the lived experience of First Nations Peoples");
    expect(result.headline).toBe("Researching the lived experience of First Nations Peoples");
  });

  it("joins all titles with pipe separator in name, uses primary for headline", () => {
    const raid = minimalRaid();
    raid.title = [
      {
        text: "Alternative name",
        type: { id: "https://vocabulary.raid.org/title.type.schema/4", schemaUri: "" },
        startDate: "2025-01-01",
      },
      {
        text: "Primary name",
        type: { id: PRIMARY_TITLE_TYPE, schemaUri: "" },
        startDate: "2025-01-01",
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.name).toBe("Alternative name | Primary name");
    expect(result.headline).toBe("Primary name");
  });

  it("falls back to first title for headline when no primary title exists", () => {
    const raid = minimalRaid();
    raid.title = [
      {
        text: "Alternative name",
        type: { id: "https://vocabulary.raid.org/title.type.schema/4", schemaUri: "" },
        startDate: "2025-01-01",
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.name).toBe("Alternative name");
    expect(result.headline).toBe("Alternative name");
  });

  it("defaults name and headline to empty string when no title", () => {
    const result = buildResearchProjectJsonLd(minimalRaid());
    expect(result.name).toBe("");
    expect(result.headline).toBe("");
  });

  it("sets @id and identifier from raid identifier", () => {
    const result = buildResearchProjectJsonLd(minimalRaid());
    expect(result["@id"]).toBe("https://raid.org/10.26259/0d7f1865");
    expect(result.identifier).toEqual({
      "@type": "PropertyValue",
      propertyID: "https://registry.identifiers.org/registry/raid",
      name: "RAiD",
      value: "https://raid.org/10.26259/0d7f1865",
    });
  });

  it("sets parentOrganization from registration agency", () => {
    const result = buildResearchProjectJsonLd(minimalRaid());
    expect(result.parentOrganization).toEqual({
      "@type": "Organization",
      "@id": "https://ror.org/038sjwq14",
      identifier: {
        "@type": "PropertyValue",
        propertyID: "https://registry.identifiers.org/registry/ror",
        name: "ROR",
        value: "https://ror.org/038sjwq14",
      },
    });
  });

  it("includes the resolved ROR name on parentOrganization when available (RAID-794)", () => {
    const raid = minimalRaid();
    // rorDetails is attached to the registration agency at build time by
    // scripts/fetch-ror.js and is not part of the generated type.
    (raid.identifier!.registrationAgency as never as { rorDetails: { name: string } }).rorDetails = {
      name: "Australian Research Data Commons",
    };

    const result = buildResearchProjectJsonLd(raid);
    expect(result.parentOrganization).toEqual({
      "@type": "Organization",
      "@id": "https://ror.org/038sjwq14",
      name: "Australian Research Data Commons",
      identifier: {
        "@type": "PropertyValue",
        propertyID: "https://registry.identifiers.org/registry/ror",
        name: "ROR",
        value: "https://ror.org/038sjwq14",
      },
    });
  });

  it("extracts primary description", () => {
    const raid = minimalRaid();
    raid.description = [
      {
        text: "Secondary description",
        type: { id: "https://vocabulary.raid.org/description.type.schema/319", schemaUri: "" },
      },
      {
        text: "The aim of the study is to investigate...",
        type: { id: PRIMARY_DESCRIPTION_TYPE, schemaUri: "" },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.description).toBe("The aim of the study is to investigate...");
  });

  it("omits description when no primary description exists", () => {
    const raid = minimalRaid();
    raid.description = [
      {
        text: "Not primary",
        type: { id: "https://vocabulary.raid.org/description.type.schema/319", schemaUri: "" },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result).not.toHaveProperty("description");
  });

  it("sets foundingDate and dissolutionDate from raid dates", () => {
    const raid = minimalRaid();
    raid.date = { startDate: "2025-01-01", endDate: "2026-12-31" };

    const result = buildResearchProjectJsonLd(raid);
    expect(result.foundingDate).toBe("2025-01-01");
    expect(result.dissolutionDate).toBe("2026-12-31");
  });

  it("omits dissolutionDate when no end date", () => {
    const result = buildResearchProjectJsonLd(minimalRaid());
    expect(result).not.toHaveProperty("dissolutionDate");
  });

  it("maps contributors to member roles with Person and ORCID identifier", () => {
    const raid = minimalRaid();
    raid.contributor = [
      {
        id: "https://orcid.org/0000-0002-4582-7728",
        schemaUri: "https://orcid.org",
        position: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/contributor.position.schema/307",
            startDate: "2025-01-01",
            endDate: "2025-12-31",
          },
        ],
        role: [
          {
            schemaUri: "https://credit.niso.org",
            id: "https://credit.niso.org/contributor-roles/data-curation/",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member).toHaveLength(2);

    const positionRole = result.member[0];
    expect(positionRole["@type"]).toBe("Role");
    expect(positionRole["@id"]).toBe("https://vocabulary.raid.org/contributor.position.schema/307");
    expect(positionRole.roleName).toBe("Principal or Chief Investigator");
    expect(positionRole.startDate).toBe("2025-01-01");
    expect(positionRole.endDate).toBe("2025-12-31");
    expect(positionRole.member).toEqual({
      "@type": "Person",
      "@id": "https://orcid.org/0000-0002-4582-7728",
      identifier: {
        "@type": "PropertyValue",
        propertyID: "https://registry.identifiers.org/registry/orcid",
        name: "ORCID",
        value: "https://orcid.org/0000-0002-4582-7728",
      },
    });

    const creditRole = result.member[1];
    expect(creditRole["@type"]).toBe("Role");
    expect(creditRole["@id"]).toBe("https://credit.niso.org/contributor-roles/data-curation/");
    expect(creditRole.roleName).toBe("Data curation");
    expect(creditRole.member["@type"]).toBe("Person");
  });

  it("derives multi-word CRediT role labels from the URI slug", () => {
    const raid = minimalRaid();
    raid.contributor = [
      {
        id: "https://orcid.org/0000-0002-4582-7728",
        schemaUri: "https://orcid.org",
        role: [
          {
            schemaUri: "https://credit.niso.org",
            id: "https://credit.niso.org/contributor-roles/funding-acquisition/",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member[0].roleName).toBe("Funding acquisition");
  });

  it("falls back to the position URI in roleName when the vocab term is unmapped", () => {
    const raid = minimalRaid();
    raid.contributor = [
      {
        id: "https://orcid.org/0000-0002-4582-7728",
        schemaUri: "https://orcid.org",
        position: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/contributor.position.schema/999",
            startDate: "2025-01-01",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member[0]["@id"]).toBe(
      "https://vocabulary.raid.org/contributor.position.schema/999"
    );
    expect(result.member[0].roleName).toBe(
      "https://vocabulary.raid.org/contributor.position.schema/999"
    );
  });

  it("maps non-funder organisations to member roles", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/04yx6dh41",
        schemaUri: "https://ror.org",
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/organisation.role.schema/185",
            startDate: "2025-01-01",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member).toHaveLength(1);
    expect(result.funder).toHaveLength(0);

    const orgRole = result.member[0];
    expect(orgRole["@type"]).toBe("Role");
    expect(orgRole["@id"]).toBe("https://vocabulary.raid.org/organisation.role.schema/185");
    expect(orgRole.roleName).toBe("Contractor");
    expect(orgRole.member).toEqual({
      "@type": "Organization",
      "@id": "https://ror.org/04yx6dh41",
      identifier: {
        "@type": "PropertyValue",
        propertyID: "https://registry.identifiers.org/registry/ror",
        name: "ROR",
        value: "https://ror.org/04yx6dh41",
      },
    });
  });

  it("includes the resolved ROR name on the member Organization when available (RAID-794)", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/03sd43014",
        schemaUri: "https://ror.org",
        rorDetails: { name: "QCIF Ltd." },
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/organisation.role.schema/185",
            startDate: "2025-01-01",
          },
        ],
        // rorDetails is attached at build time by scripts/fetch-ror.js and is
        // not part of the generated Organisation type.
      } as never,
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member[0].member).toEqual({
      "@type": "Organization",
      "@id": "https://ror.org/03sd43014",
      name: "QCIF Ltd.",
      identifier: {
        "@type": "PropertyValue",
        propertyID: "https://registry.identifiers.org/registry/ror",
        name: "ROR",
        value: "https://ror.org/03sd43014",
      },
    });
  });

  it("omits the member Organization name when ROR resolution is unavailable (RAID-794 graceful degradation)", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/03sd43014",
        schemaUri: "https://ror.org",
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/organisation.role.schema/185",
            startDate: "2025-01-01",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member[0].member).not.toHaveProperty("name");
    expect(result.member[0].member["@id"]).toBe("https://ror.org/03sd43014");
    expect(result.member[0].member.identifier.value).toBe("https://ror.org/03sd43014");
  });

  it("omits the member Organization name when the resolved name is an empty string (RAID-794)", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/03sd43014",
        schemaUri: "https://ror.org",
        rorDetails: { name: "" },
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/organisation.role.schema/185",
            startDate: "2025-01-01",
          },
        ],
      } as never,
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member[0].member).not.toHaveProperty("name");
  });

  it("maps funder organisations to funder roles", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/04yx6dh41",
        schemaUri: "https://ror.org",
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: FUNDER_ORGANISATION_ROLE,
            startDate: "2025-01-01",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member).toHaveLength(0);
    expect(result.funder).toHaveLength(1);

    const funderRole = result.funder[0];
    expect(funderRole["@id"]).toBe(FUNDER_ORGANISATION_ROLE);
    expect(funderRole.member["@type"]).toBe("Organization");
  });

  it("includes the resolved ROR name on funder Organizations too (RAID-794)", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/04yx6dh41",
        schemaUri: "https://ror.org",
        rorDetails: { name: "Australian Research Council" },
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: FUNDER_ORGANISATION_ROLE,
            startDate: "2025-01-01",
          },
        ],
      } as never,
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.funder[0].member.name).toBe("Australian Research Council");
  });

  it("splits organisation with both funder and non-funder roles", () => {
    const raid = minimalRaid();
    raid.organisation = [
      {
        id: "https://ror.org/04yx6dh41",
        schemaUri: "https://ror.org",
        role: [
          {
            schemaUri: "https://vocabulary.raid.org",
            id: "https://vocabulary.raid.org/organisation.role.schema/185",
            startDate: "2025-01-01",
          },
          {
            schemaUri: "https://vocabulary.raid.org",
            id: FUNDER_ORGANISATION_ROLE,
            startDate: "2025-02-01",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.member).toHaveLength(1);
    expect(result.funder).toHaveLength(1);
    expect(result.member[0]["@id"]).toBe("https://vocabulary.raid.org/organisation.role.schema/185");
    expect(result.funder[0]["@id"]).toBe(FUNDER_ORGANISATION_ROLE);
  });

  it("maps subjects to knowsAbout DefinedTerms", () => {
    const raid = minimalRaid();
    raid.subject = [
      {
        id: "https://linked.data.gov.au/def/anzsrc-for/2020/420399",
        schemaUri: "https://vocabs.ardc.edu.au/viewById/316",
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.knowsAbout).toEqual([
      {
        "@type": "DefinedTerm",
        "@id": "https://linked.data.gov.au/def/anzsrc-for/2020/420399",
        name: "Health services and systems not elsewhere classified",
        inDefinedTermSet: "https://vocabs.ardc.edu.au/viewById/316",
      },
    ]);
  });

  it("omits subject name when the FoR code is not in the mapping", () => {
    const raid = minimalRaid();
    raid.subject = [
      {
        id: "https://linked.data.gov.au/def/anzsrc-for/2020/000000",
        schemaUri: "https://vocabs.ardc.edu.au/viewById/316",
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.knowsAbout[0]).not.toHaveProperty("name");
    expect(result.knowsAbout[0]["@id"]).toBe(
      "https://linked.data.gov.au/def/anzsrc-for/2020/000000"
    );
  });

  it("handles empty/missing optional fields", () => {
    const result = buildResearchProjectJsonLd({});
    expect(result["@id"]).toBe("");
    expect(result.name).toBe("");
    expect(result.headline).toBe("");
    expect(result.identifier.value).toBe("");
    expect(result.parentOrganization["@id"]).toBe("");
    expect(result).not.toHaveProperty("description");
    expect(result.foundingDate).toBe("");
    expect(result).not.toHaveProperty("dissolutionDate");
    expect(result.member).toEqual([]);
    expect(result.funder).toEqual([]);
    expect(result.knowsAbout).toEqual([]);
    expect(result).not.toHaveProperty("isPartOf");
    expect(result).not.toHaveProperty("hasPart");
    expect(result).not.toHaveProperty("isBasedOn");
    expect(result).not.toHaveProperty("isRelatedTo");
    expect(result).not.toHaveProperty("citation");
  });

  it("maps related objects to citation CreativeWork nodes", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/s00442-014-2977-8",
        schemaUri: "https://doi.org/",
        type: {
          id: "https://vocabulary.raid.org/relatedObject.type.schema/250",
          schemaUri: "https://vocabulary.raid.org/relatedObject.type.schema",
        },
        category: [
          {
            id: "https://vocabulary.raid.org/relatedObject.category.id/190",
            schemaUri: "https://vocabulary.raid.org/relatedObject.category.schema",
          },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation).toEqual([
      {
        "@type": "CreativeWork",
        "@id": "https://doi.org/10.1007/s00442-014-2977-8",
        identifier: {
          "@type": "PropertyValue",
          propertyID: "https://registry.identifiers.org/registry/doi",
          name: "DOI",
          value: "https://doi.org/10.1007/s00442-014-2977-8",
        },
        additionalType: [
          "https://vocabulary.raid.org/relatedObject.category.id/190",
          "https://vocabulary.raid.org/relatedObject.type.schema/250",
          "Journal Article",
        ],
      },
    ]);
  });

  it("carries the formatted citation text on name when present", () => {
    const raid = minimalRaid();
    const relatedObject = {
      id: "https://doi.org/10.1007/s00442-014-2977-8",
      schemaUri: "https://doi.org/",
      type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
      category: [
        { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
      ],
      citation: {
        text: "Smith, J. (2014). A study of things. Oecologia, 176(2), 1-10.",
      },
    };
    // citation is added to relatedObject at build time by fetch-raids.js and is
    // not part of the generated RelatedObject type, so cast through unknown.
    raid.relatedObject = [relatedObject as unknown as (typeof raid.relatedObject)[number]];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].name).toBe(
      "Smith, J. (2014). A study of things. Oecologia, 176(2), 1-10."
    );
  });

  it("omits name when the related object has no citation text", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/no-citation",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0]).not.toHaveProperty("name");
  });

  it("includes both outputs and inputs in a single flat citation list", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/s00442-014-2977-8",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
      {
        id: "https://doi.org/10.4227/05/598bd8a2e9e76",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/269", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/191", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation).toHaveLength(2);
    expect(result.citation?.map((c) => c["@id"])).toEqual([
      "https://doi.org/10.1007/s00442-014-2977-8",
      "https://doi.org/10.4227/05/598bd8a2e9e76",
    ]);
    expect(result.citation?.[0].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.category.id/190",
      "https://vocabulary.raid.org/relatedObject.type.schema/250",
      "Journal Article",
    ]);
    expect(result.citation?.[1].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.category.id/191",
      "https://vocabulary.raid.org/relatedObject.type.schema/269",
      "Dataset",
    ]);
  });

  it("falls back to a URL identifier for a schemaUri outside the DOI/ARK/ISBN set", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://scicrunch.org/resolver/RRID:SCR_000000",
        schemaUri: "https://scicrunch.org/resolver/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/266", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].identifier).toEqual({
      "@type": "PropertyValue",
      propertyID: "https://scicrunch.org/resolver/",
      name: "URL",
      value: "https://scicrunch.org/resolver/RRID:SCR_000000",
    });
  });

  it("maps ARK and ISBN schemaUris to their identifier types", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://arks.org/12345/abcde",
        schemaUri: "https://arks.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
      },
      {
        id: "https://www.isbn-international.org/978-3-16-148410-0",
        schemaUri: "https://www.isbn-international.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/258", schemaUri: "" },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].identifier.propertyID).toBe(
      "https://registry.identifiers.org/registry/ark"
    );
    expect(result.citation?.[0].identifier.name).toBe("ARK");
    expect(result.citation?.[1].identifier.propertyID).toBe(
      "https://registry.identifiers.org/registry/isbn"
    );
    expect(result.citation?.[1].identifier.name).toBe("ISBN");
  });

  it("emits additionalType as an array when a related object has multiple categories", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/example",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
          { id: "https://vocabulary.raid.org/relatedObject.category.id/192", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.category.id/190",
      "https://vocabulary.raid.org/relatedObject.category.id/192",
      "https://vocabulary.raid.org/relatedObject.type.schema/250",
      "Journal Article",
    ]);
  });

  it("omits additionalType when a related object has no category or type", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/no-category",
        schemaUri: "https://doi.org/",
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0]).not.toHaveProperty("additionalType");
  });

  it("adds the type URI and resolved label after the category on additionalType", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.71613/86e95be1",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/269", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.category.id/190",
      "https://vocabulary.raid.org/relatedObject.type.schema/269",
      "Dataset",
    ]);
  });

  it("carries each related object's own type and no other", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.71613/dataset",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/269", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
      {
        id: "https://doi.org/10.1007/article",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    const [dataset, article] = result.citation ?? [];
    expect(dataset.additionalType).toContain("Dataset");
    expect(dataset.additionalType).not.toContain("Journal Article");
    expect(dataset.additionalType).not.toContain(
      "https://vocabulary.raid.org/relatedObject.type.schema/250"
    );
    expect(article.additionalType).toContain("Journal Article");
    expect(article.additionalType).not.toContain("Dataset");
    expect(article.additionalType).not.toContain(
      "https://vocabulary.raid.org/relatedObject.type.schema/269"
    );
  });

  it("keeps only the category on additionalType when a related object has no type", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/no-type",
        schemaUri: "https://doi.org/",
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.category.id/190",
    ]);
  });

  it("emits the type URI without a label when the type is not in the vocabulary mapping", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/unknown-type",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/9999", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.category.id/190",
      "https://vocabulary.raid.org/relatedObject.type.schema/9999",
    ]);
  });

  it("emits the type on additionalType when a related object has a type but no category", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        id: "https://doi.org/10.1007/type-only",
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.citation?.[0].additionalType).toEqual([
      "https://vocabulary.raid.org/relatedObject.type.schema/250",
      "Journal Article",
    ]);
  });

  it("skips related objects without an id", () => {
    const raid = minimalRaid();
    raid.relatedObject = [
      {
        schemaUri: "https://doi.org/",
        type: { id: "https://vocabulary.raid.org/relatedObject.type.schema/250", schemaUri: "" },
        category: [
          { id: "https://vocabulary.raid.org/relatedObject.category.id/190", schemaUri: "" },
        ],
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result).not.toHaveProperty("citation");
  });

  it("omits citation when relatedObject is empty", () => {
    const raid = minimalRaid();
    raid.relatedObject = [];

    const result = buildResearchProjectJsonLd(raid);
    expect(result).not.toHaveProperty("citation");
  });

  it("maps IsPartOf related raid to isPartOf", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        id: "https://raid.org/10.71821/a945d761",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/202",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.isPartOf).toEqual([
      {
        "@type": "ResearchProject",
        "@id": "https://raid.org/10.71821/a945d761",
        identifier: "https://raid.org/10.71821/a945d761",
      },
    ]);
    expect(result).not.toHaveProperty("hasPart");
    expect(result).not.toHaveProperty("isBasedOn");
    expect(result).not.toHaveProperty("isRelatedTo");
  });

  it("maps HasPart related raid to hasPart", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        id: "https://raid.org/10.71821/23fcbc6f",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/201",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.hasPart).toEqual([
      {
        "@type": "ResearchProject",
        "@id": "https://raid.org/10.71821/23fcbc6f",
        identifier: "https://raid.org/10.71821/23fcbc6f",
      },
    ]);
  });

  it("maps IsDerivedFrom related raid to isBasedOn", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        id: "https://raid.org/10.26259/abcd1234",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/200",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.isBasedOn).toEqual([
      {
        "@type": "ResearchProject",
        "@id": "https://raid.org/10.26259/abcd1234",
        identifier: "https://raid.org/10.26259/abcd1234",
      },
    ]);
  });

  it("maps other relationship types to isRelatedTo with relationshipType", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        id: "https://raid.org/10.26259/efgh5678",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/204",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.isRelatedTo).toEqual([
      {
        "@type": "ResearchProject",
        "@id": "https://raid.org/10.26259/efgh5678",
        identifier: "https://raid.org/10.26259/efgh5678",
        relationshipType: "https://vocabulary.raid.org/relatedRaid.type.schema/204",
        relationshipTypeName: "Continues",
      },
    ]);
  });

  it("omits relationshipTypeName when the relationship type is not in the mapping", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        id: "https://raid.org/10.26259/efgh5678",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/999",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.isRelatedTo?.[0].relationshipType).toBe(
      "https://vocabulary.raid.org/relatedRaid.type.schema/999"
    );
    expect(result.isRelatedTo?.[0]).not.toHaveProperty("relationshipTypeName");
  });

  it("groups multiple related raids under correct properties", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        id: "https://raid.org/10.71821/a945d761",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/202",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
      {
        id: "https://raid.org/10.71821/bbb11111",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/202",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
      {
        id: "https://raid.org/10.26259/child1234",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/201",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
      {
        id: "https://raid.org/10.26259/cont5678",
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/204",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result.isPartOf).toHaveLength(2);
    expect(result.hasPart).toHaveLength(1);
    expect(result.isRelatedTo).toHaveLength(1);
    expect(result).not.toHaveProperty("isBasedOn");
  });

  it("skips related raids without an id", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [
      {
        type: {
          id: "https://vocabulary.raid.org/relatedRaid.type.schema/202",
          schemaUri: "https://vocabulary.raid.org/relatedRaid.type.schema",
        },
      },
    ];

    const result = buildResearchProjectJsonLd(raid);
    expect(result).not.toHaveProperty("isPartOf");
  });

  it("omits relationship properties when relatedRaid is empty", () => {
    const raid = minimalRaid();
    raid.relatedRaid = [];

    const result = buildResearchProjectJsonLd(raid);
    expect(result).not.toHaveProperty("isPartOf");
    expect(result).not.toHaveProperty("hasPart");
    expect(result).not.toHaveProperty("isBasedOn");
    expect(result).not.toHaveProperty("isRelatedTo");
  });
});

// RAID-855: a contributor or organisation holding several roles is described once.
// The first Role for an entity (in document order: member, then funder) carries the
// full Person/Organization node; later Roles reference it by "@type" and "@id" only.
describe("buildResearchProjectJsonLd member de-duplication (RAID-855)", () => {
  const ORCID = "https://orcid.org/0009-0003-5419-6248";
  const ROR = "https://ror.org/04yx6dh41";
  const POSITION = "https://vocabulary.raid.org/contributor.position.schema/307";
  const NON_FUNDER_ROLE = "https://vocabulary.raid.org/organisation.role.schema/185";
  const OTHER_NON_FUNDER_ROLE = "https://vocabulary.raid.org/organisation.role.schema/184";
  const CREDIT_ROLES = [
    "https://credit.niso.org/contributor-roles/conceptualization/",
    "https://credit.niso.org/contributor-roles/data-curation/",
    "https://credit.niso.org/contributor-roles/formal-analysis/",
    "https://credit.niso.org/contributor-roles/funding-acquisition/",
    "https://credit.niso.org/contributor-roles/investigation/",
    "https://credit.niso.org/contributor-roles/methodology/",
    "https://credit.niso.org/contributor-roles/project-administration/",
    "https://credit.niso.org/contributor-roles/writing-original-draft/",
  ];

  function contributor(id: string, positions: number, creditRoles: string[]) {
    return {
      id,
      schemaUri: "https://orcid.org",
      position: Array.from({ length: positions }, () => ({
        schemaUri: "https://vocabulary.raid.org",
        id: POSITION,
        startDate: "2025-01-01",
      })),
      role: creditRoles.map((roleId) => ({ schemaUri: "https://credit.niso.org", id: roleId })),
    };
  }

  function organisation(id: string, roleIds: string[]) {
    return {
      id,
      schemaUri: "https://ror.org",
      role: roleIds.map((roleId) => ({
        schemaUri: "https://vocabulary.raid.org",
        id: roleId,
        startDate: "2025-01-01",
      })),
    };
  }

  const isFull = (node: { identifier?: unknown }) => node.identifier !== undefined;

  it("describes a contributor with 1 position and 8 CRediT roles once", () => {
    const raid = minimalRaid();
    raid.contributor = [contributor(ORCID, 1, CREDIT_ROLES)];

    const { member } = buildResearchProjectJsonLd(raid);

    expect(member).toHaveLength(9);
    expect(member.filter((role) => isFull(role.member))).toHaveLength(1);
    expect(member[0].member).toEqual({
      "@type": "Person",
      "@id": ORCID,
      identifier: {
        "@type": "PropertyValue",
        propertyID: "https://registry.identifiers.org/registry/orcid",
        name: "ORCID",
        value: ORCID,
      },
    });
    for (const role of member.slice(1)) {
      expect(role.member).toEqual({ "@type": "Person", "@id": ORCID });
    }
  });

  it("keeps every Role entry when it de-duplicates the member node", () => {
    const raid = minimalRaid();
    raid.contributor = [contributor(ORCID, 1, CREDIT_ROLES.slice(0, 2))];

    const { member } = buildResearchProjectJsonLd(raid);

    expect(member.map((role) => role["@id"])).toEqual([POSITION, CREDIT_ROLES[0], CREDIT_ROLES[1]]);
    expect(member.map((role) => role.roleName)).toEqual([
      "Principal or Chief Investigator",
      "Conceptualization",
      "Data curation",
    ]);
  });

  it("describes an organisation with several non-funder roles once", () => {
    const raid = minimalRaid();
    raid.organisation = [organisation(ROR, [NON_FUNDER_ROLE, OTHER_NON_FUNDER_ROLE])];

    const { member } = buildResearchProjectJsonLd(raid);

    expect(member).toHaveLength(2);
    expect(member.filter((role) => isFull(role.member))).toHaveLength(1);
    expect(member[0].member.identifier).toBeDefined();
    expect(member[1].member).toEqual({ "@type": "Organization", "@id": ROR });
  });

  it("describes an organisation holding a funder and a non-funder role once across both arrays", () => {
    const raid = minimalRaid();
    raid.organisation = [organisation(ROR, [FUNDER_ORGANISATION_ROLE, NON_FUNDER_ROLE])];

    const { member, funder } = buildResearchProjectJsonLd(raid);

    expect(member).toHaveLength(1);
    expect(funder).toHaveLength(1);
    const fullNodes = [...member, ...funder].filter((role) => isFull(role.member));
    expect(fullNodes).toHaveLength(1);
    // Document order is member first, so the member Role carries the full node.
    expect(member[0].member.identifier).toBeDefined();
    expect(funder[0].member).toEqual({ "@type": "Organization", "@id": ROR });
  });

  it("describes an organisation with only funder roles once", () => {
    const raid = minimalRaid();
    raid.organisation = [organisation(ROR, [FUNDER_ORGANISATION_ROLE, FUNDER_ORGANISATION_ROLE])];

    const { member, funder } = buildResearchProjectJsonLd(raid);

    expect(member).toHaveLength(0);
    expect(funder).toHaveLength(2);
    expect(isFull(funder[0].member)).toBe(true);
    expect(funder[1].member).toEqual({ "@type": "Organization", "@id": ROR });
  });

  it("keeps the resolved ROR name on the full organisation node only", () => {
    const raid = minimalRaid();
    raid.organisation = [
      { ...organisation(ROR, [NON_FUNDER_ROLE, FUNDER_ORGANISATION_ROLE]), rorDetails: { name: "QCIF Ltd." } } as never,
    ];

    const { member, funder } = buildResearchProjectJsonLd(raid);

    expect(member[0].member.name).toBe("QCIF Ltd.");
    expect(funder[0].member).not.toHaveProperty("name");
  });

  it("leaves a single-role contributor and organisation fully described", () => {
    const raid = minimalRaid();
    raid.contributor = [contributor(ORCID, 1, [])];
    raid.organisation = [organisation(ROR, [NON_FUNDER_ROLE])];

    const { member } = buildResearchProjectJsonLd(raid);

    expect(member).toHaveLength(2);
    expect(member.every((role) => isFull(role.member))).toBe(true);
  });

  it("describes each of several entities once, independently", () => {
    const otherOrcid = "https://orcid.org/0000-0002-4582-7728";
    const raid = minimalRaid();
    raid.contributor = [contributor(ORCID, 1, CREDIT_ROLES.slice(0, 2)), contributor(otherOrcid, 1, CREDIT_ROLES.slice(0, 1))];
    raid.organisation = [organisation(ROR, [NON_FUNDER_ROLE, OTHER_NON_FUNDER_ROLE, FUNDER_ORGANISATION_ROLE])];

    const { member, funder } = buildResearchProjectJsonLd(raid);

    const all = [...member, ...funder];
    for (const id of [ORCID, otherOrcid, ROR]) {
      const roles = all.filter((role) => role.member["@id"] === id);
      expect(roles.filter((role) => isFull(role.member))).toHaveLength(1);
      expect(roles.length).toBeGreaterThan(1);
    }
    expect(all.filter((role) => role.member["@id"] === otherOrcid)).toHaveLength(2);
  });

  it("does not share a member object between Role entries", () => {
    const raid = minimalRaid();
    raid.contributor = [contributor(ORCID, 1, CREDIT_ROLES.slice(0, 1))];

    const { member } = buildResearchProjectJsonLd(raid);

    expect(member[1].member).not.toBe(member[0].member);
  });
});
