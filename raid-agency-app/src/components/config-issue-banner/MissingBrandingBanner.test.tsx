import { describe, expect, it } from "vitest";
import { render, screen } from "@testing-library/react";
import { MissingBrandingBanner } from "./MissingBrandingBanner";

describe("MissingBrandingBanner", () => {
  it("names the theme and says the default look is shown", () => {
    render(<MissingBrandingBanner themeName="surf-branding" />);

    expect(screen.getByRole("status")).toHaveTextContent(
      "The branding for the theme surf-branding is missing from app-config.json, so the default RAiD look is shown."
    );
  });

  it("tells administrators how to fix it and cannot be dismissed", () => {
    render(<MissingBrandingBanner themeName="surf-branding" />);

    const banner = screen.getByRole("status");
    expect(banner).toHaveTextContent("add a theme, header or footer section to app-config.json");
    expect(banner).toHaveTextContent("raid-custom");
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("shows the theme name as plain text, not as markup", () => {
    render(<MissingBrandingBanner themeName="<b>x</b>" />);

    expect(screen.getByRole("status")).toHaveTextContent("<b>x</b>");
    expect(document.querySelector("b")).toBeNull();
  });
});
