import { describe, expect, it } from "vitest";
import { render, screen } from "@testing-library/react";
import { OrcidButton } from "./OrcidButton";

const ORCID = "https://orcid.org/0000-0002-1825-0097";

const renderButton = (status: string) =>
  render(
    <OrcidButton
      // eslint-disable-next-line @typescript-eslint/no-explicit-any
      contributor={{ id: ORCID, uuid: "u1", status } as any}
    />
  );

describe("OrcidButton", () => {
  it("shows the iD alone, with the authenticated icon, when authenticated", () => {
    renderButton("AUTHENTICATED");

    const link = screen.getByRole("link", { name: `authenticated ${ORCID}` });
    expect(link).toHaveTextContent(ORCID);
    expect(link).not.toHaveTextContent("(");
  });

  it.each([
    ["UNAUTHENTICATED", "unauthenticated"],
    ["AWAITING_AUTHENTICATION", "awaiting authentication"],
    ["AUTHENTICATION_FAILED", "authentication failed"],
    ["AUTHENTICATION_REVOKED", "authentication revoked"],
  ])("shows the iD and a label for %s", (status, label) => {
    renderButton(status);

    expect(
      screen.getByRole("link", { name: new RegExp(`${ORCID} \\(${label}\\)`) })
    ).toBeInTheDocument();
  });

  it.each(["", "SOMETHING_NEW"])(
    "still shows the iD for an unrecognised status '%s'",
    (status) => {
      renderButton(status);

      expect(
        screen.getByRole("link", { name: new RegExp(ORCID) })
      ).toHaveTextContent(ORCID);
    }
  );
});
