// Signs in as the RAiD test user through Keycloak's token endpoint and saves the
// browser session to e2e/.auth/raid-user.json, so signed-in tests can reuse it.
// Credentials come from environment variables. On a laptop, put them in a .env file
// in the raid-agency-app folder (never commit that file). In the pipeline they come
// from repository secrets:
//   RAID_TEST_USER=...
//   RAID_TEST_PASSWORD=...
// Optional: RAID_APP_URL and RAID_KEYCLOAK_URL (default to the test environment).
import { readFileSync, existsSync, mkdirSync } from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';
import { type Page } from '@playwright/test';

// This repository uses ES modules, where __dirname does not exist, so work it out here.
const here = path.dirname(fileURLToPath(import.meta.url));

export const RAID_APP = process.env.RAID_APP_URL ?? 'https://app.test.raid.org.au';
export const RAID_KEYCLOAK = process.env.RAID_KEYCLOAK_URL ?? 'https://iam.test.raid.org.au';
export const RAID_REALM = 'raid';
export const RAID_CLIENT = 'raid-api';
// e2e/.auth/ is already ignored by Git in this repository. Never commit this file.
export const AUTH_FILE = path.join(here, '../.auth/raid-user.json');

// Small .env reader, so no extra package is needed. Variables that are already set win.
function loadEnv(): void {
  const file = path.join(here, '../../.env');
  if (!existsSync(file)) return;
  for (const line of readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/);
    if (m && process.env[m[1]] === undefined) process.env[m[1]] = m[2].replace(/^["']|["']$/g, '');
  }
}

export async function signInAndSave(page: Page): Promise<void> {
  loadEnv();
  const username = process.env.RAID_TEST_USER;
  const password = process.env.RAID_TEST_PASSWORD;
  if (!username || !password) {
    throw new Error('RAID_TEST_USER and RAID_TEST_PASSWORD are not set. Add them to your .env file, or to the repository secrets.');
  }
  const res = await page.request.post(
    `${RAID_KEYCLOAK}/realms/${RAID_REALM}/protocol/openid-connect/token`,
    { form: { grant_type: 'password', client_id: RAID_CLIENT, username, password } },
  );
  if (!res.ok()) throw new Error(`Sign-in failed: HTTP ${res.status()} ${await res.text()}`);
  const t = await res.json();
  await page.goto(RAID_APP);
  await page.evaluate(
    ({ token, refreshToken, idToken }) =>
      localStorage.setItem('__e2e_auth_tokens__', JSON.stringify({ token, refreshToken, idToken })),
    { token: t.access_token, refreshToken: t.refresh_token, idToken: t.id_token },
  );
  await page.reload();
  await page.waitForSelector('[data-testid="app-nav-bar"]', { timeout: 20000 });
  mkdirSync(path.dirname(AUTH_FILE), { recursive: true });
  await page.context().storageState({ path: AUTH_FILE });
}
