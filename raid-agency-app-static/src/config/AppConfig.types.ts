/**
 * AppConfig — the full runtime configuration for the RAiD static site.
 *
 * Loaded from public/app-config.json at build time.
 * Non-secret values only; secrets are always environment variables.
 *
 * nginx also serves the file as /app-config.json (and can proxy it from
 * APP_CONFIG_URL), but only the Google Analytics ids are read from it at
 * runtime. The header and footer branding is read at build time, so changing
 * it needs a rebuild.
 */

export interface LogoConfig {
  src: string;
  alt: string;
  link?: string;
  height?: number;
}

export interface FooterLink {
  label: string;
  path: string;
}

export interface SocialLink {
  platform: string;
  url: string;
}

export interface TopBarConfig {
  show: boolean;
  label: string;
  href: string;
  height: string;
}

export interface FooterMainConfig {
  logos: LogoConfig[];
  text: string[];
}

export const FOOTER_VARIANTS = ["generic", "ardc"] as const;
export type FooterVariant = (typeof FOOTER_VARIANTS)[number];

export interface FooterConfig {
  /** `false` hides the footer. Defaults to true. */
  show: boolean;
  /**
   * `generic` (the default) is a simple footer with the configured links and
   * the support and contact addresses. `ardc` is the ARDC footer component,
   * which loads a script from ardc.edu.au.
   */
  variant: FooterVariant;
  main: FooterMainConfig;
  links: FooterLink[];
  copyright: string;
  showSocialLinks: boolean;
  socialLinks: SocialLink[];
}

export interface AnalyticsConfig {
  gaMeasurementId?: string;
  gaMeasurementIdDemo?: string;
}

export interface CachingConfig {
  enabled: boolean;
  ttlMs: number;
}

export interface AppConfig {
  /** RAiD API base URL, e.g. https://app.demo.raid.org.au */
  apiEndpoint?: string;
  /** Keycloak IAM base URL */
  iamEndpoint?: string;
  /** Keycloak client ID for public data fetching */
  iamClientId?: string;
  /** Keycloak client ID for the raid-dumper (embargoed data) */
  raidDumperClientId?: string;
  /** Environment name: prod | demo | test | dev */
  raidEnv?: string;
  /**
   * Base URL of this agency's RAiD web app, e.g. https://app.demo.raid.org.au.
   * Used for the Show in RAiD App, Edit in RAiD App and new RAiD links. A
   * trailing slash is tolerated. Required: the data fetch script stops the
   * build if it is missing from public/app-config.json. Typed as optional
   * only because the type also describes the config before validation.
   */
  appUrl?: string;
  /**
   * The helpdesk address, shown in the footer. Required: the data fetch script
   * stops the build if it is missing or blank in public/app-config.json.
   * Typed as optional only because the type also describes the config before
   * validation.
   */
  supportEmail?: string;
  /** A second, general contact address, shown after the helpdesk address. Optional. */
  contactEmail?: string;
  /** Public URL this site is served from (used for the sitemap) */
  siteUrl?: string;
  /**
   * Base URL of the global RAiD resolver, shown above the title and copied to
   * the clipboard. Should be https://raid.org/ for every agency, as raid.org
   * redirects each handle to the agency's landing page. A missing trailing
   * slash is tolerated. Defaults to https://raid.org/. Replaces the old
   * `raidUrl` key, which is now ignored.
   */
  raidResolverUrl?: string;
  /** Google Analytics measurement IDs */
  analytics?: AnalyticsConfig;
  /** Citation-cache settings for the data-fetch scripts */
  caching?: CachingConfig;
  /** Header branding */
  header: {
    topBar: TopBarConfig;
  };
  /** Footer branding */
  footer: FooterConfig;
}

/** Backwards-compat alias used by existing components */
export type SiteConfig = AppConfig;
