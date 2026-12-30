import { describe, expect, it } from "vitest";
import { isResearcherPath } from "./useGoogleAnalytics";

describe("isResearcherPath", () => {
  it.each([
    "/invitations/abc123",
    "/invitations/a-long.token_value",
    "/orcid/callback",
    "/orcid/callback/",
  ])("keeps analytics off %s", (path) => {
    expect(isResearcherPath(path)).toBe(true);
  });

  it.each([
    "/",
    "/raids",
    "/raids/10.82841/abc123",
    "/orcid/success",
    "/invites",
    "/invitation",
    "/orcid/callbacks",
  ])("leaves analytics on for %s", (path) => {
    expect(isResearcherPath(path)).toBe(false);
  });
});
