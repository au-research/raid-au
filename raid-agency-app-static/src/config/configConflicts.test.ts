import { describe, expect, it } from "vitest";
import {
  describeConfigConflicts,
  findConfigConflicts,
} from "../../scripts/configConflicts.js";

const demoFile = {
  apiEndpoint: "https://api.demo.raid.org.au",
  iamEndpoint: "https://iam.demo.raid.org.au",
  iamClientId: "static-page-client",
  raidEnv: "demo",
};

describe("findConfigConflicts", () => {
  it("reports nothing when no environment variable is set", () => {
    expect(findConfigConflicts(demoFile, {})).toEqual([]);
  });

  it("reports nothing when the environment agrees with the file", () => {
    expect(
      findConfigConflicts(demoFile, {
        API_ENDPOINT: "https://api.demo.raid.org.au",
        RAID_ENV: "demo",
      })
    ).toEqual([]);
  });

  it("ignores a trailing slash and surrounding whitespace", () => {
    expect(
      findConfigConflicts(demoFile, {
        API_ENDPOINT: " https://api.demo.raid.org.au/ ",
      })
    ).toEqual([]);
  });

  it("reports the demo file being used for another environment", () => {
    expect(
      findConfigConflicts(demoFile, {
        API_ENDPOINT: "https://api.prod.raid.org.au",
        RAID_ENV: "prod",
      })
    ).toEqual([
      {
        key: "apiEndpoint",
        envVar: "API_ENDPOINT",
        fileValue: "https://api.demo.raid.org.au",
        envValue: "https://api.prod.raid.org.au",
      },
      {
        key: "raidEnv",
        envVar: "RAID_ENV",
        fileValue: "demo",
        envValue: "prod",
      },
    ]);
  });

  it("ignores a value the file does not set", () => {
    expect(
      findConfigConflicts({}, { API_ENDPOINT: "https://api.prod.raid.org.au" })
    ).toEqual([]);
  });

  it("ignores an empty environment variable", () => {
    expect(findConfigConflicts(demoFile, { RAID_ENV: "" })).toEqual([]);
  });

  it("does not check variables that are not paired with a file value", () => {
    expect(findConfigConflicts(demoFile, { SOMETHING_ELSE: "x" })).toEqual([]);
  });
});

describe("describeConfigConflicts", () => {
  it("names each key, both values and the variable", () => {
    const text = describeConfigConflicts([
      { key: "raidEnv", envVar: "RAID_ENV", fileValue: "demo", envValue: "prod" },
    ]);
    expect(text).toContain('raidEnv: the file says "demo", RAID_ENV says "prod"');
  });
});
