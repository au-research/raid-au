/**
 * Config loader for the Astro static site.
 *
 * Reads public/app-config.json and deep-merges it with defaultConfig.
 * If the file is absent the site renders with default (no branding).
 *
 * The same file is served at /app-config.json by nginx, but only the Google
 * Analytics ids are read from it again in the browser. Everything else,
 * including the header and footer branding, is read here at build time and
 * baked into the static HTML, so changing the served file does not change it
 * and a rebuild is needed.
 *
 * Usage in .astro components:
 *   import { getSiteConfig } from "@/config";
 *   const config = getSiteConfig();
 */

import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import type { AppConfig } from "./AppConfig.types";
import defaultConfig from "./defaultConfig";
import { findLegacyKeys } from "./legacyKeys";
import {
  hasUnknownFooterVariant,
  readContactEmail,
  readFooterVariant,
  readSupportEmail,
} from "./footerSettings";
import { DEFAULT_RAID_URL } from "@/utils/raid-url";

function deepMerge<T extends Record<string, any>>(
  target: T,
  source: Partial<T>
): T {
  const result = { ...target };

  for (const key of Object.keys(source) as Array<keyof T>) {
    const sourceVal = source[key];
    const targetVal = target[key];

    if (
      sourceVal &&
      typeof sourceVal === "object" &&
      !Array.isArray(sourceVal) &&
      targetVal &&
      typeof targetVal === "object" &&
      !Array.isArray(targetVal)
    ) {
      result[key] = deepMerge(
        targetVal as Record<string, any>,
        sourceVal as Record<string, any>
      ) as T[keyof T];
    } else if (sourceVal !== undefined) {
      result[key] = sourceVal as T[keyof T];
    }
  }

  return result;
}

function loadConfig(): AppConfig {
  try {
    const configPath = resolve("public", "app-config.json");
    const raw = readFileSync(configPath, "utf-8");
    const customConfig = JSON.parse(raw) as Partial<AppConfig>;
    for (const { oldKey, newKey } of findLegacyKeys(customConfig)) {
      console.warn(
        `[appConfig] "${oldKey}" is no longer used and is ignored. Use "${newKey}" instead (defaults to ${DEFAULT_RAID_URL}).`
      );
    }
    const settings = customConfig as Record<string, unknown>;
    if (hasUnknownFooterVariant(settings)) {
      console.warn(
        '[appConfig] footer.variant must be "generic" or "ardc". Using "generic".'
      );
    }
    const merged = deepMerge(defaultConfig, customConfig);
    merged.supportEmail = readSupportEmail(settings);
    merged.contactEmail = readContactEmail(settings);
    merged.footer = { ...merged.footer, variant: readFooterVariant(settings) };
    return merged;
  } catch (error) {
    console.warn(
      "[appConfig] Could not load public/app-config.json, falling back to defaults.",
      error
    );
    return defaultConfig;
  }
}

const appConfig: AppConfig = loadConfig();

export function getSiteConfig(): AppConfig {
  return appConfig;
}

export default appConfig;
