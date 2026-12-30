// RAID-1069: every setting in the shipped app-config.json examples appears in
// the deployment guide by its full path, so a provider can find what each one
// does. A setting added to an example without a line in the guide fails here.

import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(__dirname, "..", "..");
const GUIDE = join(ROOT, "..", "doc", "UI", "raid-agency-app", "DEPLOYMENT.md");
const EXAMPLES = [
  "app-config-examples/app-config.template.json",
  "app-config-examples/app-config.ardc.example.json",
];

type Json = { [key: string]: unknown };

/**
 * Dotted paths of every setting. A list of objects (for example footer.links)
 * counts as one setting, documented as a list of { label, path }. Keys that
 * start with "_" are notes inside the file, not settings.
 */
function settingPaths(node: Json, prefix = ""): string[] {
  return Object.entries(node).flatMap(([key, value]) => {
    if (key.startsWith("_")) return [];
    const path = prefix + key;
    const isObject = value !== null && typeof value === "object" && !Array.isArray(value);
    return isObject ? settingPaths(value as Json, path + ".") : [path];
  });
}

describe("deployment guide covers the example configs (RAID-1069)", () => {
  const guide = readFileSync(GUIDE, "utf-8");
  const paths = [
    ...new Set(
      EXAMPLES.flatMap((file) =>
        settingPaths(JSON.parse(readFileSync(join(ROOT, file), "utf-8")) as Json)
      )
    ),
  ].sort();

  it("finds the settings it is checking", () => {
    expect(paths).toContain("supportEmail");
    expect(paths).toContain("theme.palette.primary.main");
    expect(paths).toContain("organisation.name");
  });

  it.each(paths)("documents %s", (path) => {
    expect(guide).toContain(path);
  });
});
