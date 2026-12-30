// RAID-1036: the config files the repository ships for the landing pages hold
// no ARDC addresses, hosts or analytics IDs, so copying one never points a
// deployment at ARDC's environment. app-config.ardc.example.json is left out on
// purpose: it shows what an ARDC deployment sets.

import { describe, expect, it } from "vitest";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(__dirname, "..", "..");

const SHIPPED_FILES = ["public/app-config.json", "app-config.template.json"];

// Anything that would point at ARDC's environment or report to ARDC's analytics.
const ARDC_VALUES = [
  "raid.org.au",
  "ardc.edu.au",
  "au-research",
  "nectar.org.au",
  "G-W9D3GE8Z32",
  "G-4Y9QZVVJ4W",
];

const read = (file: string): string => readFileSync(join(ROOT, file), "utf-8");

describe.each(SHIPPED_FILES)("%s (RAID-1036)", (file) => {
  const text = read(file);
  const config = JSON.parse(text) as Record<string, any>;

  it.each(ARDC_VALUES)("holds no %s", (value) => {
    expect(text).not.toContain(value);
  });

  it("does not turn the ARDC footer or top bar on", () => {
    expect(config.footer?.variant ?? "generic").toBe("generic");
    expect(config.header?.topBar?.show ?? false).toBe(false);
  });

  it("sets no real Google Analytics ids", () => {
    // The template shows the format with placeholders such as G-XXXXXXXXXX.
    for (const id of [config.analytics?.gaMeasurementId, config.analytics?.gaMeasurementIdDemo]) {
      if (id !== undefined) expect(id).toMatch(/^G-[XY]+$/);
    }
  });

  it("sets every setting the build requires", () => {
    for (const key of ["apiEndpoint", "iamEndpoint", "iamClientId", "raidEnv", "appUrl", "siteUrl", "supportEmail"]) {
      expect(config[key], key).toBeTruthy();
    }
  });
});

describe("app-config.ardc.example.json (RAID-1036)", () => {
  it("keeps the ARDC values that the shipped files no longer hold", () => {
    expect(existsSync(join(ROOT, "app-config.ardc.example.json"))).toBe(true);
    const config = JSON.parse(read("app-config.ardc.example.json")) as Record<string, any>;

    expect(config.footer.variant).toBe("ardc");
    expect(config.appUrl).toContain("raid.org.au");
    expect(config.siteUrl).toContain("raid.org.au");
    expect(config.supportEmail).toContain("ardc.edu.au");
  });
});
