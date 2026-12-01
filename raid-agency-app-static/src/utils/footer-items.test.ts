import { describe, expect, it } from "vitest";
import { buildFooterItems, isSafeFooterLink } from "./footer-items";

const links = [
  { label: "Privacy policy", path: "https://example.org/privacy" },
  { label: "services@example.org", path: "mailto:services@example.org" },
];

describe("isSafeFooterLink (RAID-1071)", () => {
  it.each([
    ["https", { label: "A", path: "https://example.org" }],
    ["mailto", { label: "A", path: "mailto:a@example.org" }],
  ])("accepts a %s link with a label", (_name, link) => {
    expect(isSafeFooterLink(link)).toBe(true);
  });

  it.each([
    ["plain http", { label: "A", path: "http://example.org" }],
    ["javascript:", { label: "A", path: "javascript:alert(1)" }],
    ["a relative path", { label: "A", path: "/privacy" }],
    ["no label", { label: "  ", path: "https://example.org" }],
    ["no address", { label: "A" }],
    ["not an object", "https://example.org"],
  ])("rejects a link with %s", (_name, link) => {
    expect(isSafeFooterLink(link)).toBe(false);
  });
});

describe("buildFooterItems: generic variant", () => {
  it("shows the links, then the support address", () => {
    const items = buildFooterItems({ variant: "generic", links, supportEmail: "help@example.org" });

    expect(items.map((i) => i.kind)).toEqual(["link", "link", "support"]);
    expect(items[2]).toEqual({
      kind: "support",
      prefix: "Support",
      label: "help@example.org",
      href: "mailto:help@example.org",
      external: false,
    });
  });

  it("adds the contact address after support when it is set", () => {
    const items = buildFooterItems({
      variant: "generic",
      links: [],
      supportEmail: "help@example.org",
      contactEmail: "contact@example.org",
    });

    expect(items.map((i) => `${i.prefix}: ${i.label}`)).toEqual([
      "Support: help@example.org",
      "Contact: contact@example.org",
    ]);
    expect(items[1].href).toBe("mailto:contact@example.org");
  });

  it("shows only the support address when nothing else is set", () => {
    const items = buildFooterItems({ variant: "generic", links: [], supportEmail: "help@example.org" });

    expect(items).toHaveLength(1);
    expect(items[0].kind).toBe("support");
  });

  it("treats a blank contact address as not set", () => {
    const items = buildFooterItems({
      variant: "generic",
      links: [],
      supportEmail: "help@example.org",
      contactEmail: "   ",
    });

    expect(items.map((i) => i.kind)).toEqual(["support"]);
  });

  it("drops unsafe links and keeps the safe ones", () => {
    const items = buildFooterItems({
      variant: "generic",
      links: [
        { label: "Bad", path: "javascript:alert(1)" },
        { label: "Privacy policy", path: "https://example.org/privacy" },
      ],
      supportEmail: "help@example.org",
    });

    expect(items.map((i) => i.label)).toEqual(["Privacy policy", "help@example.org"]);
  });

  it("opens web links in a new tab and mailto links in the same tab", () => {
    const items = buildFooterItems({ variant: "generic", links, supportEmail: "help@example.org" });

    expect(items.map((i) => i.external)).toEqual([true, false, false]);
  });

  it("names no ARDC address", () => {
    const items = buildFooterItems({ variant: "generic", links: [], supportEmail: "help@example.org" });

    expect(JSON.stringify(items)).not.toMatch(/ardc|raid\.org\.au/i);
  });
});

describe("buildFooterItems: ardc variant", () => {
  it("returns only the web links, because the ARDC footer has its own help links", () => {
    const items = buildFooterItems({ variant: "ardc", links, supportEmail: "help@example.org" });

    expect(items.map((i) => i.label)).toEqual(["Privacy policy"]);
  });
});
