// The configuration reference (doc/UI/configuration/README.md) lists every
// setting the web app validates, in the right table: required to start,
// required for full functionality, or optional. A rule added or moved in
// ConfigValidation.ts without a matching change to the page fails here.

import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { CONFIG_FIELD_RULES } from "./ConfigValidation";

const DOC = join(__dirname, "..", "..", "..", "doc", "UI", "configuration", "README.md");
const doc = readFileSync(DOC, "utf-8").replace(/\r\n/g, "\n");

/** The text from one heading up to the next heading of the same or a higher level. */
function section(startHeading: string, endHeading: string): string {
  const start = doc.indexOf(startHeading);
  const end = doc.indexOf(endHeading, start + startHeading.length);
  expect(start, `heading "${startHeading}" is in the page`).toBeGreaterThanOrEqual(0);
  expect(end, `heading "${endHeading}" follows it`).toBeGreaterThan(start);
  return doc.slice(start, end);
}

const required = section("### Required to start the app", "### Required for full functionality");
const fullFunctionality = section("### Required for full functionality", "### Optional");
const optional = section("### Optional", "### No longer read");

// Objects such as `header` or `theme` are listed by their fields, not on their own.
const GROUPS = new Set(["theme", "header", "header.logo", "footer", "organisation"]);
const SECTION_DOCUMENTED_BY_FIELDS = (path: string) => GROUPS.has(path);

describe("configuration reference lists the web app settings in the right table", () => {
  const rules = CONFIG_FIELD_RULES.filter((rule) => !SECTION_DOCUMENTED_BY_FIELDS(rule.path));

  const blocking = rules.filter((rule) => rule.level === "blocking" && !rule.optional);
  const warningRequired = rules.filter((rule) => rule.level === "warning" && !rule.optional);
  const optionalRules = rules.filter((rule) => rule.optional);

  it("checks the settings it means to", () => {
    expect(blocking.map((rule) => rule.path)).toContain("supportEmail");
    expect(warningRequired.map((rule) => rule.path)).toContain("services.staticProd");
    expect(optionalRules.map((rule) => rule.path)).toContain("organisation.name");
  });

  it.each(blocking.map((rule) => rule.path))("%s is in the required to start table", (path) => {
    expect(required).toContain(`\`${path}\``);
  });

  it.each(warningRequired.map((rule) => rule.path))(
    "%s is in the required for full functionality table",
    (path) => {
      expect(fullFunctionality).toContain(`\`${path}\``);
    }
  );

  it.each(optionalRules.map((rule) => rule.path))("%s is in the optional table", (path) => {
    // theme has its own row; every other optional rule is listed by its full path.
    expect(optional).toContain(`\`${path}\``);
  });

  it("does not list an optional setting as required", () => {
    for (const rule of optionalRules) {
      expect(required).not.toContain(`| \`${rule.path}\` |`);
      expect(fullFunctionality).not.toContain(`| \`${rule.path}\` |`);
    }
  });
});
