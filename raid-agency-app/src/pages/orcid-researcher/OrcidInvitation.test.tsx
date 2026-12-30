import { beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

const getInvitation = vi.fn();
const startAuthentication = vi.fn();
const redirectTo = vi.fn();

vi.mock("@/services/orcid-researcher", () => ({
  getInvitation: (...args: unknown[]) => getInvitation(...args),
  startAuthentication: (...args: unknown[]) => startAuthentication(...args),
  redirectTo: (...args: unknown[]) => redirectTo(...args),
}));

import { OrcidInvitation } from "./OrcidInvitation";

const INVITATION = {
  orcidId: "https://orcid.org/0000-0002-1825-0097",
  raidTitle: "Reef survey",
  servicePointName: "Example University",
  clientName: "RAiD AU",
  registrationAgencyName: "RAiD AU Registration Agency",
  contactEmail: "privacy@example.org",
  expiresAt: "2027-01-20T01:00:00Z",
};

const renderPage = () =>
  render(
    <MemoryRouter initialEntries={["/invitations/tok123"]}>
      <Routes>
        <Route path="/invitations/:token" element={<OrcidInvitation />} />
      </Routes>
    </MemoryRouter>
  );

describe("OrcidInvitation", () => {
  beforeEach(() => {
    getInvitation.mockReset().mockResolvedValue({ ok: true, value: INVITATION });
    startAuthentication.mockReset();
    redirectTo.mockReset();
  });

  it("loads the invitation for the token in the address", async () => {
    renderPage();

    await screen.findByTestId("invitation-details");
    expect(getInvitation).toHaveBeenCalledWith("tok123");
  });

  it("shows the RAiD, who registered it, the iD, the permission and the contact", async () => {
    renderPage();

    const details = await screen.findByTestId("invitation-details");
    expect(details).toHaveTextContent("Reef survey");
    expect(details).toHaveTextContent("Example University");
    expect(details).toHaveTextContent("0000-0002-1825-0097");
    expect(screen.getByText("RAiD AU")).toBeInTheDocument();
    expect(
      screen.getByText(/RAiD AU Registration Agency at privacy@example.org/)
    ).toBeInTheDocument();
  });

  it("works without a RAiD title or service point name", async () => {
    getInvitation.mockResolvedValue({
      ok: true,
      value: { ...INVITATION, raidTitle: null, servicePointName: null },
    });
    renderPage();

    const details = await screen.findByTestId("invitation-details");
    expect(details).not.toHaveTextContent("RAiD:");
    expect(details).not.toHaveTextContent("Registered by:");
  });

  it("leaves Remember me unticked by default", async () => {
    renderPage();
    await screen.findByTestId("invitation-details");

    expect(screen.getByRole("checkbox")).not.toBeChecked();
  });

  it("starts ORCID sign-in with the choice and sends the browser there", async () => {
    startAuthentication.mockResolvedValue({
      ok: true,
      value: "https://orcid.org/oauth/authorize?state=s",
    });
    renderPage();
    await screen.findByTestId("invitation-details");

    fireEvent.click(screen.getByRole("checkbox"));
    fireEvent.click(screen.getByTestId("authenticate-with-orcid"));

    await waitFor(() => expect(redirectTo).toHaveBeenCalled());
    expect(startAuthentication).toHaveBeenCalledWith("tok123", true);
    expect(redirectTo).toHaveBeenCalledWith("https://orcid.org/oauth/authorize?state=s");
  });

  it("sends Remember me as false when it is not ticked", async () => {
    startAuthentication.mockResolvedValue({ ok: true, value: "https://orcid.org/x" });
    renderPage();
    await screen.findByTestId("invitation-details");

    fireEvent.click(screen.getByTestId("authenticate-with-orcid"));

    await waitFor(() => expect(startAuthentication).toHaveBeenCalledWith("tok123", false));
  });

  it("does not redirect when the sign-in cannot be started, and says why", async () => {
    startAuthentication.mockResolvedValue({ ok: false, code: "UNSAFE_REDIRECT" });
    renderPage();
    await screen.findByTestId("invitation-details");

    fireEvent.click(screen.getByTestId("authenticate-with-orcid"));

    expect(await screen.findByTestId("researcher-error")).toHaveTextContent(
      /not ORCID's/
    );
    expect(redirectTo).not.toHaveBeenCalled();
    expect(screen.getByTestId("authenticate-with-orcid")).toBeEnabled();
  });

  it.each([
    ["INVITATION_NOT_FOUND", /not valid/],
    ["INVITATION_USED", /already been used/],
    ["INVITATION_EXPIRED", /expired/],
    ["UNAVAILABLE", /not available right now/],
  ])("shows a clear message for %s", async (code, message) => {
    getInvitation.mockResolvedValue({ ok: false, code });
    renderPage();

    expect(await screen.findByTestId("researcher-error")).toHaveTextContent(message);
    expect(screen.queryByTestId("authenticate-with-orcid")).toBeNull();
  });
});
