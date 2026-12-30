import { StrictMode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";

const completeAuthentication = vi.fn();
vi.mock("@/services/orcid-researcher", () => ({
  completeAuthentication: (...args: unknown[]) => completeAuthentication(...args),
}));

import { OrcidCallback } from "./OrcidCallback";

const TYPED = "https://orcid.org/0000-0002-1825-0097";

const authenticated = (overrides = {}) => ({
  ok: true,
  value: {
    outcome: "AUTHENTICATED",
    orcidId: TYPED,
    typedOrcidId: TYPED,
    raidTitle: "Reef survey",
    servicePointName: "Example University",
    remembered: false,
    invitationExpiresAt: "2027-01-20T01:00:00Z",
    ...overrides,
  },
});

const renderPage = (search: string, strict = false) => {
  const page = (
    <MemoryRouter initialEntries={[`/orcid/callback${search}`]}>
      <OrcidCallback />
    </MemoryRouter>
  );
  return render(strict ? <StrictMode>{page}</StrictMode> : page);
};

describe("OrcidCallback", () => {
  beforeEach(() => {
    completeAuthentication.mockReset().mockResolvedValue(authenticated());
    window.history.replaceState(null, "", "/orcid/callback?state=s1&code=c1");
  });

  it("passes state and code to the updater unchanged", async () => {
    renderPage("?state=s1&code=c1");

    await screen.findByTestId("outcome-authenticated");
    expect(completeAuthentication).toHaveBeenCalledWith({
      state: "s1",
      code: "c1",
      error: null,
    });
  });

  it("passes an ORCID error through, and shows that nothing was given", async () => {
    completeAuthentication.mockResolvedValue({
      ok: true,
      value: { ...authenticated().value, outcome: "DECLINED", orcidId: null },
    });
    renderPage("?state=s1&error=access_denied");

    const declined = await screen.findByTestId("outcome-declined");
    expect(declined).toHaveTextContent(/Nothing was changed/);
    expect(completeAuthentication).toHaveBeenCalledWith({
      state: "s1",
      code: null,
      error: "access_denied",
    });
  });

  it("calls the updater once, even when React runs the effect twice", async () => {
    renderPage("?state=s1&code=c1", true);

    await screen.findByTestId("outcome-authenticated");
    expect(completeAuthentication).toHaveBeenCalledTimes(1);
  });

  it("removes the one-time code and state from the address bar", async () => {
    renderPage("?state=s1&code=c1");

    await screen.findByTestId("outcome-authenticated");
    expect(window.location.search).toBe("");
    expect(window.location.pathname).toBe("/orcid/callback");
  });

  it("shows the signed-in iD, the RAiD and who registered it", async () => {
    renderPage("?state=s1&code=c1");

    const outcome = await screen.findByTestId("outcome-authenticated");
    expect(outcome).toHaveTextContent("0000-0002-1825-0097");
    expect(outcome).toHaveTextContent("Reef survey");
    expect(outcome).toHaveTextContent("Example University");
    expect(screen.queryByTestId("orcid-differs")).toBeNull();
  });

  it("warns when the iD signed in with differs from the one entered", async () => {
    completeAuthentication.mockResolvedValue(
      authenticated({ orcidId: "https://orcid.org/0000-0001-5109-3700" })
    );
    renderPage("?state=s1&code=c1");

    const warning = await screen.findByTestId("orcid-differs");
    expect(warning).toHaveTextContent("0000-0001-5109-3700");
    expect(warning).toHaveTextContent("0000-0002-1825-0097");
  });

  it("says when Remember me was applied", async () => {
    completeAuthentication.mockResolvedValue(authenticated({ remembered: true }));
    renderPage("?state=s1&code=c1");

    expect(await screen.findByText(/one-way fingerprint/)).toBeInTheDocument();
  });

  it.each([
    ["INVALID_SIGN_IN_STATE", /could not be completed/],
    ["ORCID_SIGN_IN_FAILED", /ORCID could not complete/],
    ["INVITATION_EXPIRED", /expired/],
    ["UNAVAILABLE", /not available right now/],
  ])("shows a clear message for %s", async (code, message) => {
    completeAuthentication.mockResolvedValue({ ok: false, code });
    renderPage("?state=s1&code=c1");

    expect(await screen.findByTestId("researcher-error")).toHaveTextContent(message);
  });

  it.each(["", "?state=s1", "?code=c1", "?error=access_denied"])(
    "makes no call and explains the page for the address '%s'",
    async (search) => {
      renderPage(search);

      await waitFor(() =>
        expect(screen.getByTestId("researcher-error")).toHaveTextContent(
          /invitation email/
        )
      );
      expect(completeAuthentication).not.toHaveBeenCalled();
    }
  );
});
