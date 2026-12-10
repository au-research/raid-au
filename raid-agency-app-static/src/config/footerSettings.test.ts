import { describe, expect, it } from "vitest";
import { readSupportEmail, readContactEmail, readFooterVariant } from "./footerSettings";

describe("readSupportEmail (RAID-1071)", () => {
  it("returns a set address, trimmed", () => {
    expect(readSupportEmail({ supportEmail: "  help@example.org " })).toBe("help@example.org");
  });

  it.each([undefined, null, "", "   ", 5, {}])("treats %j as missing", (value) => {
    expect(readSupportEmail({ supportEmail: value })).toBeUndefined();
  });
});

describe("readContactEmail", () => {
  it("returns a set address and ignores a blank or wrong one", () => {
    expect(readContactEmail({ contactEmail: "contact@example.org" })).toBe("contact@example.org");
    expect(readContactEmail({ contactEmail: "  " })).toBeUndefined();
    expect(readContactEmail({})).toBeUndefined();
  });
});

describe("readFooterVariant", () => {
  it("defaults to generic", () => {
    expect(readFooterVariant({})).toBe("generic");
    expect(readFooterVariant({ footer: {} })).toBe("generic");
  });

  it("accepts generic and ardc", () => {
    expect(readFooterVariant({ footer: { variant: "ardc" } })).toBe("ardc");
    expect(readFooterVariant({ footer: { variant: "generic" } })).toBe("generic");
  });

  it("falls back to generic for an unknown value", () => {
    expect(readFooterVariant({ footer: { variant: "fancy" } })).toBe("generic");
  });
});
