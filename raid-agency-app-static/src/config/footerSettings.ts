// Reads the footer settings from the raw app-config.json (RAID-1071).
// supportEmail and contactEmail are top-level settings, read from the file
// only, because the Astro pages read the file and an environment variable
// would pass the build check without reaching the footer.

import { FOOTER_VARIANTS, type FooterVariant } from "./AppConfig.types";

type Raw = Record<string, unknown>;

function nonBlankText(value: unknown): string | undefined {
  return typeof value === "string" && value.trim() !== "" ? value.trim() : undefined;
}

function footerVariantValue(raw: Raw): unknown {
  const footer = raw.footer;
  return footer !== null && typeof footer === "object" ? (footer as Raw).variant : undefined;
}

const isKnownVariant = (value: unknown): value is FooterVariant =>
  (FOOTER_VARIANTS as readonly unknown[]).includes(value);

/** The helpdesk address. Required: a blank or non-text value counts as missing. */
export function readSupportEmail(raw: Raw): string | undefined {
  return nonBlankText(raw.supportEmail);
}

/** A second contact address. Optional. */
export function readContactEmail(raw: Raw): string | undefined {
  return nonBlankText(raw.contactEmail);
}

/** `generic` (the default) or `ardc`. An unknown value falls back to `generic`. */
export function readFooterVariant(raw: Raw): FooterVariant {
  const variant = footerVariantValue(raw);
  return isKnownVariant(variant) ? variant : "generic";
}

/** True when footer.variant is set to something that is not a known variant. */
export function hasUnknownFooterVariant(raw: Raw): boolean {
  const variant = footerVariantValue(raw);
  return variant !== undefined && !isKnownVariant(variant);
}
