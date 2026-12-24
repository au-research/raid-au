import { Page } from '@playwright/test';

// Set 2 (RAID-1065 and related branding tickets).
// These helpers change what the browser is told, not the deployed site:
// the app asks for /app-config.json and /realms/<realm>/theme, and we answer those two requests.
// The branch environment for feature/RAID-1065 (PR #802). Do not use test, demo or prod for this set.
export const APP = process.env.APP_TEST_URL ?? 'https://app-raid-1065.test.raid.org.au';
export const KEYCLOAK = process.env.KEYCLOAK_TEST_URL ?? 'https://iam.test.raid.org.au';
export const REALM = process.env.KEYCLOAK_REALM ?? 'raid';

// Answers the theme lookup with a theme name, or null for "no theme".
export async function themeIs(page: Page, loginTheme: string | null) {
  await page.route(`**/realms/${REALM}/theme`, (route) =>
    route.fulfill({
      json: { loginTheme },
      headers: { 'access-control-allow-origin': '*' },
    }),
  );
}

// Makes the theme lookup fail: 'network' aborts it, a number returns that status,
// 'empty' returns a body without loginTheme.
export async function themeFails(page: Page, how: 'network' | 'empty' | number) {
  await page.route(`**/realms/${REALM}/theme`, (route) => {
    if (how === 'network') return route.abort();
    if (how === 'empty') return route.fulfill({ json: {}, headers: { 'access-control-allow-origin': '*' } });
    return route.fulfill({ status: how, body: 'error', headers: { 'access-control-allow-origin': '*' } });
  });
}

// Delays the theme answer, to see the loading spinner.
export async function themeDelayed(page: Page, loginTheme: string | null, ms: number) {
  await page.route(`**/realms/${REALM}/theme`, async (route) => {
    await new Promise((r) => setTimeout(r, ms));
    await route.fulfill({ json: { loginTheme }, headers: { 'access-control-allow-origin': '*' } });
  });
}

// Serves the site's real app-config.json with some values changed.
// A value of undefined removes that top-level key.
export async function configWith(page: Page, overrides: Record<string, unknown>) {
  await page.route('**/app-config.json', async (route) => {
    const response = await route.fetch();
    const config = await response.json();
    for (const [key, value] of Object.entries(overrides)) {
      if (value === undefined) delete config[key];
      else config[key] = value;
    }
    await route.fulfill({ response, json: config });
  });
}
