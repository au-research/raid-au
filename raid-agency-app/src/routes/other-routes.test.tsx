import { describe, expect, it } from "vitest";
import { isValidElement } from "react";
import { ProtectedRoute } from "@/pages/protected-route";
import { ROUTES } from "@/constants/routes";
import { otherRoutes } from "./other-routes";

describe("researcher routes (RAID-977)", () => {
  it.each([ROUTES.INVITATION, ROUTES.ORCID_CALLBACK])(
    "%s is public: it is not behind the login gate",
    (path) => {
      const route = otherRoutes.find((candidate) => candidate.path === path);

      expect(route).toBeDefined();
      expect(isValidElement(route?.element)).toBe(true);
      expect((route?.element as { type: unknown }).type).not.toBe(ProtectedRoute);
      expect(route?.children).toBeUndefined();
    }
  );

  it("uses the paths the updater contract names", () => {
    expect(ROUTES.INVITATION).toBe("/invitations/:token");
    expect(ROUTES.ORCID_CALLBACK).toBe("/orcid/callback");
  });
});
