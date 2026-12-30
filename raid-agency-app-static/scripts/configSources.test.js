import { describe, expect, it } from "vitest";
import {
  configSummaryLines,
  describeSources,
  findConflicts,
  FILE_LABEL,
} from "./configSources.js";

const file = {
  apiEndpoint: "https://api.test.raid.org.au",
  iamEndpoint: "https://iam.test.raid.org.au",
  iamClientId: "static-page-client",
  raidDumperClientId: "raid-access-handler",
  raidEnv: "test",
};

describe("describeSources", () => {
  it("reports the file as the source when the file sets a value", () => {
    const sources = describeSources(file, {});
    const iam = sources.find((s) => s.key === "iamEndpoint");

    expect(iam.value).toBe("https://iam.test.raid.org.au");
    expect(iam.source).toBe(FILE_LABEL);
  });

  it("falls back to the environment variable when the file does not set it", () => {
    const sources = describeSources({}, { IAM_ENDPOINT: "https://iam.demo.raid.org.au" });
    const iam = sources.find((s) => s.key === "iamEndpoint");

    expect(iam.value).toBe("https://iam.demo.raid.org.au");
    expect(iam.source).toBe("environment variable IAM_ENDPOINT");
  });

  it("reports a setting that neither sets", () => {
    const iam = describeSources({}, {}).find((s) => s.key === "iamEndpoint");

    expect(iam.value).toBeUndefined();
    expect(iam.source).toBe("not set");
  });

  it("treats a blank environment variable as not set", () => {
    const iam = describeSources({}, { IAM_ENDPOINT: "" }).find((s) => s.key === "iamEndpoint");

    expect(iam.source).toBe("not set");
  });
});

describe("findConflicts", () => {
  it("finds an environment variable that the file overrides with a different value", () => {
    const conflicts = findConflicts(file, { IAM_ENDPOINT: "https://iam.demo.raid.org.au" });

    expect(conflicts).toEqual([
      {
        key: "iamEndpoint",
        envName: "IAM_ENDPOINT",
        fileValue: "https://iam.test.raid.org.au",
        envValue: "https://iam.demo.raid.org.au",
      },
    ]);
  });

  it("finds nothing when the file and the variable agree", () => {
    expect(findConflicts(file, { IAM_ENDPOINT: "https://iam.test.raid.org.au" })).toEqual([]);
  });

  it("finds nothing when only one of them is set", () => {
    expect(findConflicts({}, { IAM_ENDPOINT: "https://iam.demo.raid.org.au" })).toEqual([]);
    expect(findConflicts(file, {})).toEqual([]);
  });
});

describe("configSummaryLines", () => {
  it("lists every setting with its source", () => {
    const text = configSummaryLines(file, {}).join("\n");

    expect(text).toContain("iamEndpoint");
    expect(text).toContain("https://iam.test.raid.org.au [public/app-config.json]");
    expect(text).toContain("static-page-client [public/app-config.json]");
    expect(text).not.toContain("WARNING");
  });

  it("warns when an environment variable is ignored because the file differs", () => {
    const text = configSummaryLines(file, { IAM_ENDPOINT: "https://iam.demo.raid.org.au" }).join("\n");

    expect(text).toContain('WARNING: IAM_ENDPOINT is "https://iam.demo.raid.org.au"');
    expect(text).toContain('sets iamEndpoint to "https://iam.test.raid.org.au"');
    expect(text).toContain("The file takes precedence");
  });

  it("never prints a secret", () => {
    const text = configSummaryLines(file, {
      IAM_CLIENT_SECRET: "super-secret-value",
      RAID_DUMPER_CLIENT_SECRET: "another-secret-value",
    }).join("\n");

    expect(text).not.toContain("super-secret-value");
    expect(text).not.toContain("another-secret-value");
    expect(text).not.toContain("SECRET");
  });
});
