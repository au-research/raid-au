// What the landing page footer shows (RAID-1071). Kept apart from the Astro
// component so it can be unit tested.

import type { FooterLink, FooterVariant } from "@/config/AppConfig.types";

export interface FooterItem {
  kind: "link" | "support" | "contact";
  /** "Support" or "Contact" for the address items. */
  prefix?: string;
  label: string;
  href: string;
  /** True for a web link, which opens in a new tab. mailto links open in place. */
  external: boolean;
}

/**
 * True for a link a person can safely follow: it has a label, and its address
 * is an https or mailto address. Relative paths, plain http, javascript: and
 * every other scheme are rejected. Same rule as the web app's footer links.
 */
export function isSafeFooterLink(link: unknown): link is FooterLink {
  if (link === null || typeof link !== "object") return false;
  const { label, path } = link as Record<string, unknown>;
  if (typeof label !== "string" || label.trim() === "") return false;
  if (typeof path !== "string") return false;
  try {
    const { protocol } = new URL(path);
    return protocol === "https:" || protocol === "mailto:";
  } catch {
    return false;
  }
}

const isWebLink = (path: string) => path.startsWith("https:");

interface Input {
  variant: FooterVariant;
  links: unknown[];
  supportEmail?: string;
  contactEmail?: string;
}

/**
 * The generic footer lists the configured links, then the support address and,
 * if set, the contact address. The ARDC footer has its own help links, so it
 * is given only the web links.
 */
export function buildFooterItems({ variant, links, supportEmail, contactEmail }: Input): FooterItem[] {
  const safe = links.filter(isSafeFooterLink);

  if (variant === "ardc") {
    return safe
      .filter((link) => isWebLink(link.path))
      .map((link) => ({ kind: "link", label: link.label, href: link.path, external: true }));
  }

  const items: FooterItem[] = safe.map((link) => ({
    kind: "link",
    label: link.label,
    href: link.path,
    external: isWebLink(link.path),
  }));

  const support = supportEmail?.trim();
  if (support) {
    items.push({ kind: "support", prefix: "Support", label: support, href: `mailto:${support}`, external: false });
  }
  const contact = contactEmail?.trim();
  if (contact) {
    items.push({ kind: "contact", prefix: "Contact", label: contact, href: `mailto:${contact}`, external: false });
  }
  return items;
}
