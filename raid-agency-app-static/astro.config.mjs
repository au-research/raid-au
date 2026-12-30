// @ts-check
import { defineConfig } from "astro/config";
import { readFileSync } from "fs";
import { dirname, resolve } from "path";
import { fileURLToPath } from "url";

import tailwindcss from "@tailwindcss/vite";
import sitemap from "@astrojs/sitemap";

const __dirname = dirname(fileURLToPath(import.meta.url));

const embargoedRaids = JSON.parse(
  readFileSync(resolve(__dirname, "src/raw-data/embargoed-raids.json"), "utf-8")
);
const embargoedHandles = new Set(embargoedRaids.map((/** @type {{ handle: string }} */ r) => r.handle));

// siteUrl is required: there is no default, so one agency's address can never
// end up in another agency's sitemap or links.
let siteUrl = "";
try {
  const appConfig = JSON.parse(
    readFileSync(resolve(__dirname, "public/app-config.json"), "utf-8")
  );
  if (typeof appConfig.siteUrl === "string") siteUrl = appConfig.siteUrl.trim();
} catch {
  // file absent or unreadable: reported below
}
if (!siteUrl) {
  throw new Error(
    'siteUrl is missing from public/app-config.json. Set it to the public address this site is served from, for example "https://static.your-env.raid.org.au".'
  );
}

// https://astro.build/config
export default defineConfig({
  site: siteUrl,
  integrations: [
    sitemap({
      filter: (page) => {
        if (page.endsWith(".json/") || page.endsWith(".download/")) return false;

        const { pathname } = new URL(page);

        // Exclude the embargoed listing page
        if (pathname.startsWith("/embargoed")) return false;

        // Exclude individual embargoed RAiD pages
        const match = pathname.match(/^\/raids\/(.+?)\/?$/);
        if (match && embargoedHandles.has(match[1])) return false;

        return true;
      },
    }),
  ],
  vite: {
    plugins: [tailwindcss()],
  },
});
