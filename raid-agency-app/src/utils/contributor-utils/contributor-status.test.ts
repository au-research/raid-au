import { describe, expect, it } from "vitest";
import {
  CONTRIBUTOR_STATUS,
  contributorStatusLabel,
  isContributorAuthenticated,
} from "./contributor-status";

describe("contributorStatusLabel", () => {
  it.each([
    ["AUTHENTICATED", "authenticated"],
    ["UNAUTHENTICATED", "unauthenticated"],
    ["AWAITING_AUTHENTICATION", "awaiting authentication"],
    ["AUTHENTICATION_FAILED", "authentication failed"],
    ["AUTHENTICATION_REVOKED", "authentication revoked"],
  ])("labels %s as %s", (status, label) => {
    expect(contributorStatusLabel(status)).toBe(label);
  });

  it("has a label for every status the API can return", () => {
    for (const status of Object.values(CONTRIBUTOR_STATUS)) {
      expect(contributorStatusLabel(status)).toBeTruthy();
    }
  });

  it.each([undefined, null, "", "PENDING", "SOMETHING_NEW"])(
    "returns undefined for %s",
    (status) => {
      expect(contributorStatusLabel(status)).toBeUndefined();
    }
  );
});

describe("isContributorAuthenticated", () => {
  it("is true only for AUTHENTICATED", () => {
    expect(isContributorAuthenticated("AUTHENTICATED")).toBe(true);
    expect(isContributorAuthenticated("AUTHENTICATION_REVOKED")).toBe(false);
    expect(isContributorAuthenticated(undefined)).toBe(false);
  });
});
