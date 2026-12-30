// RAID-1069: every setting in app-config.template.json appears in the static
// site documentation by its full path, so a provider can find what each one
// does and whether it is read at build time. A setting added to the template
// without a line in the documentation fails here.

import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(__dirname, "..", "..");
const TEMPLATE = join(ROOT, "app-config.template.json");
const DOCS = join(ROOT, "..", "doc", "UI", "raid-agency-app-static", "DOCUMENTATION.md");

type Json = { [key: string]: unknown };

/**
 * Dotted paths of every setting. A list of objects (for example footer.links)
 * counts as one setting. Keys that start with "_" are notes in the file.
 */
function settingPaths(node: Json, prefix = ""): string[] {
  return Object.entries(node).flatMap(([key, value]) => {
    if (key.startsWith("_")) return [];
    const path = prefix + key;
    const isObject = value !== null && typeof value === "object" && !Array.isArray(value);
    return isObject ? settingPaths(value as Json, path + ".") : [path];
  });
}

describe("static site documentation covers the template (RAID-1069)", () => {
  const docs = readFileSync(DOCS, "utf-8");
  const paths = settingPaths(JSON.parse(readFileSync(TEMPLATE, "utf-8")) as Json).sort();

  it("finds the settings it is checking", () => {
    expect(paths).toContain("appUrl");
    expect(paths).toContain("header.topBar.show");
    expect(paths).toContain("footer.show");
  });

  it.each(paths)("documents %s", (path) => {
    expect(docs).toContain(path);
  });
});
