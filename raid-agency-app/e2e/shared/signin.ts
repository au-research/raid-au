// Signs in as the RAiD test user without using the Keycloak login page.
// It asks the Keycloak token endpoint for tokens (direct grant) and puts them
// in the browser's localStorage, the same way the raid-au repo's own e2e tests do.
// The username and password come from environment variables (repository secrets in the
// pipeline, or a .env file in the raid-agency-app folder on a laptop). They are never printed.
import { type Page } from '@playwright/test';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

// This repository uses ES modules, where __dirname does not exist.
const here = path.dirname(fileURLToPath(import.meta.url));

function readEnvFile(): Record<string, string> {
  const file = path.resolve(here, '../../.env');
  const out: Record<string, string> = {};
  if (!fs.existsSync(file)) return out;
  for (const line of fs.readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/);
    if (m) out[m[1]] = m[2].replace(/^["']|["']$/g, '');
  }
  return out;
}

export async function signInAsTestUser(page: Page, appUrl: string) {
  const env = { ...readEnvFile(), ...process.env } as Record<string, string | undefined>;
  const username = env.RAID_TEST_USER;
  const password = env.RAID_TEST_PASSWORD;
  const keycloak = env.RAID_KEYCLOAK_URL ?? 'https://iam.test.raid.org.au';
  const realm = env.RAID_KEYCLOAK_REALM ?? 'raid';
  const clientId = env.RAID_KEYCLOAK_CLIENT_ID ?? 'raid-api';
  if (!username || !password) {
    throw new Error('RAID_TEST_USER and RAID_TEST_PASSWORD are not set. Add them to your .env file, or to the repository secrets.');
  }
  const res = await page.request.post(`${keycloak}/realms/${realm}/protocol/openid-connect/token`, {
    form: { grant_type: 'password', client_id: clientId, username, password },
  });
  if (!res.ok()) {
    // Show the status and Keycloak's error code only, never the credentials.
    const body = await res.json().catch(() => ({}));
    throw new Error(`Sign-in failed: HTTP ${res.status()} ${body.error ?? ''} ${body.error_description ?? ''}`);
  }
  const t = await res.json();
  await page.goto(appUrl);
  await page.evaluate(({ token, refreshToken, idToken }) => {
    localStorage.setItem('__e2e_auth_tokens__', JSON.stringify({ token, refreshToken, idToken }));
  }, { token: t.access_token, refreshToken: t.refresh_token, idToken: t.id_token });
  await page.reload();
  await page.waitForFunction(() => !window.location.pathname.startsWith('/login'), { timeout: 20000 });
}
