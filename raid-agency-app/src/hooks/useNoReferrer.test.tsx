import { describe, expect, it } from "vitest";
import { render } from "@testing-library/react";
import { useNoReferrer } from "./useNoReferrer";

const Probe = () => {
  useNoReferrer();
  return null;
};

const referrerMetas = () =>
  document.head.querySelectorAll('meta[name="referrer"][content="no-referrer"]');

describe("useNoReferrer", () => {
  it("adds a no-referrer policy while mounted and removes it afterwards", () => {
    const { unmount } = render(<Probe />);
    expect(referrerMetas()).toHaveLength(1);

    unmount();
    expect(referrerMetas()).toHaveLength(0);
  });
});
