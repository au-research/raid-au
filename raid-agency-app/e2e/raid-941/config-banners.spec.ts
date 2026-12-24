import { test, expect, Page, Locator } from '@playwright/test';

const BASE = process.env.RAID_APP_URL ?? 'https://app.test.raid.org.au';
const KEYCLOAK = /\/realms\/[^/]+\/protocol\/openid-connect\/auth/;

type Config = Record<string, any>;

// Reads the real config at run time, changes it in memory and gives it to the app.
// Nothing is changed in the real bucket, so there is nothing to restore afterwards.
async function withConfig(page: Page, mutate: (cfg: Config) => void) {
  await page.route('**/app-config.json*', async (route) => {
    const response = await route.fetch();
    const cfg = (await response.json()) as Config;
    mutate(cfg);
    await route.fulfill({ response, json: cfg });
  });
}

async function originalConfig(page: Page): Promise<Config> {
  const res = await page.request.get(`${BASE}/app-config.json`);
  expect(res.ok(), 'the real config can be read').toBeTruthy();
  return (await res.json()) as Config;
}

// Banners must show field keys only. Values that look like URLs or email addresses must never appear.
function sensitiveValues(obj: any): string[] {
  if (obj === null || typeof obj !== 'object') {
    return typeof obj === 'string' && obj.length > 6 && /https?:\/\/|@|\.(org|com|au)\b/.test(obj) ? [obj] : [];
  }
  return Object.values(obj).flatMap(sensitiveValues);
}
function expectNoValues(text: string, original: Config) {
  for (const value of sensitiveValues(original)) {
    expect(text, `the banner must not show the value ${value}`).not.toContain(value);
  }
}

const alertOf = (page: Page) => page.getByRole('alert');
const statusOf = (page: Page) => page.getByRole('status');
const removeKeycloakUrl = (cfg: Config) => { delete cfg.keycloak.url; };
const removeOrcidService = (cfg: Config) => { delete cfg.services.orcid; };

test.describe('RAID-941: configuration banners (test site, nothing changed in the bucket)', () => {
  test.describe.configure({ timeout: 60000 });

  test('T941-01: no config banners, and /login goes straight to Keycloak', async ({ page }) => {
    await page.goto(`${BASE}/`);
    await expect(page.getByText(/RAiD Sign-in/i).first()).toBeVisible();
    await expect(alertOf(page)).toHaveCount(0);
    await expect(statusOf(page)).toHaveCount(0);

    const fresh = await page.context().browser()!.newContext();
    const login = await fresh.newPage();
    await login.goto(`${BASE}/login`);
    await login.waitForURL(KEYCLOAK, { timeout: 20000 });
    await expect(login.getByRole('button', { name: /continue to log in/i })).toHaveCount(0);
    await fresh.close();
  });

  test('T941-02: missing keycloak.url shows a red banner on every page', async ({ page }) => {
    const original = await originalConfig(page);
    await withConfig(page, removeKeycloakUrl);
    for (const path of ['/', '/raids', '/login']) {
      await test.step(`page ${path}`, async () => {
        await page.goto(`${BASE}${path}`);
        const alert = alertOf(page);
        await expect(alert).toBeVisible({ timeout: 15000 });
        await expect(alert).toContainText('This site is not configured correctly');
        await expect(alert).toContainText('The app cannot start. Missing: keycloak.url.');
        await expect(page.getByRole('button', { name: 'Reload' })).toBeVisible();
        await expect(page.getByRole('navigation')).toHaveCount(0);
        expect((await page.locator('body').innerText()).trim().length, 'the page is not blank').toBeGreaterThan(50);
        expectNoValues(await alert.innerText(), original);
      });
    }
  });

  test('T941-02 step 4: two missing keys are both named', async ({ page }) => {
    const original = await originalConfig(page);
    await withConfig(page, (cfg) => { delete cfg.keycloak.url; delete cfg.apiBaseUrl; });
    await page.goto(`${BASE}/`);
    await expect(alertOf(page)).toContainText('Missing: keycloak.url, apiBaseUrl.');
    expectNoValues(await alertOf(page).innerText(), original);
  });

  test('T941-03: apiBaseUrl without https shows an invalid-URL banner and not the value', async ({ page }) => {
    const original = await originalConfig(page);
    const bad = String(original.apiBaseUrl).replace('https://', '');
    await withConfig(page, (cfg) => { cfg.apiBaseUrl = bad; });
    await page.goto(`${BASE}/`);
    const alert = alertOf(page);
    await expect(alert).toContainText('Invalid: apiBaseUrl (not a valid URL).');
    expect(await alert.innerText()).not.toContain(bad);
    expectNoValues(await alert.innerText(), original);
  });

  test('T941-04: a broken config file shows the load-failure banner', async ({ page }) => {
    await page.route('**/app-config.json*', (r) =>
      r.fulfill({ status: 200, contentType: 'application/json', body: '{ a: 1, }' }));
    await page.goto(`${BASE}/`);
    await expect(alertOf(page)).toContainText('The app cannot start because its configuration file could not be loaded.');
    await expect(page.getByRole('button', { name: 'Reload' })).toBeVisible();
    expect((await page.locator('body').innerText()).trim().length).toBeGreaterThan(50);
  });

  test('T941-04 step 3: a missing config file (404) shows the same banner', async ({ page }) => {
    await page.route('**/app-config.json*', (r) => r.fulfill({ status: 404 }));
    await page.goto(`${BASE}/`);
    await expect(alertOf(page)).toContainText('configuration file could not be loaded');
  });

  test('T941-05: missing services.orcid shows an amber banner on every page, and the app works', async ({ page }) => {
    await withConfig(page, removeOrcidService);
    for (const path of ['/', '/login', '/raids']) {
      await test.step(`page ${path}`, async () => {
        await page.goto(`${BASE}${path}`);
        await expect(statusOf(page)).toContainText('Some configuration is missing: services.orcid.', { timeout: 15000 });
        await expect(statusOf(page)).toContainText('Some features may not work as expected.');
        await expect(alertOf(page)).toHaveCount(0);
      });
    }
  });

  test('T941-05 step 4: an invalid services.staticProd shows an amber banner', async ({ page }) => {
    await withConfig(page, (cfg) => { cfg.services.staticProd = 'static.prod.raid.org.au'; });
    await page.goto(`${BASE}/`);
    await expect(statusOf(page)).toContainText('Some configuration is invalid: services.staticProd (not a valid URL).');
    expect(await statusOf(page).innerText()).not.toContain('static.prod.raid.org.au');
  });

  test('T941-06: a missing app block names both ORCID text keys', async ({ page }) => {
    await withConfig(page, (cfg) => { delete cfg.app; });
    await page.goto(`${BASE}/`);
    await expect(statusOf(page)).toContainText('app.orcid.placeholder');
    await expect(statusOf(page)).toContainText('app.orcid.helpText');
  });

  test('T941-07: with a warning, /login shows the banner and a Continue to log in card', async ({ page }) => {
    await withConfig(page, removeOrcidService);
    await page.goto(`${BASE}/login`);
    await expect(statusOf(page)).toContainText('Some configuration is missing: services.orcid.');
    await expect(page.getByText('Log in to RAiD')).toBeVisible();
    await page.getByRole('button', { name: /continue to log in/i }).click();
    await page.waitForURL(KEYCLOAK, { timeout: 20000 });
  });

  test.describe('T941-08: banner behaviour', () => {
    test('red banner is role=alert, cannot be dismissed, shows no values', async ({ page }) => {
      const original = await originalConfig(page);
      await withConfig(page, removeKeycloakUrl);
      await page.goto(`${BASE}/`);
      const banner = alertOf(page);
      await expect(banner).toBeVisible();
      await expect(banner.getByRole('button', { name: /close|dismiss/i })).toHaveCount(0);
      expectNoValues(await banner.innerText(), original);
    });

    test('amber banner is role=status, cannot be dismissed, shows no values', async ({ page }) => {
      const original = await originalConfig(page);
      await withConfig(page, removeOrcidService);
      await page.goto(`${BASE}/`);
      const banner = statusOf(page);
      await expect(banner).toBeVisible();
      await expect(banner.getByRole('button', { name: /close|dismiss/i })).toHaveCount(0);
      expectNoValues(await banner.innerText(), original);
    });

    test('Reload works by keyboard', async ({ page }) => {
      let configRequests = 0;
      page.on('request', (r) => { if (r.url().includes('app-config.json')) configRequests++; });
      await withConfig(page, removeKeycloakUrl);
      await page.goto(`${BASE}/`);
      const reload = page.getByRole('button', { name: 'Reload' });
      await expect(reload).toBeVisible();
      await focusByTab(page, reload);
      const before = configRequests;
      await page.keyboard.press('Enter');
      await expect.poll(() => configRequests, { timeout: 15000 }).toBeGreaterThan(before);
    });

    test('Continue to log in works by keyboard', async ({ page }) => {
      await withConfig(page, removeOrcidService);
      await page.goto(`${BASE}/login`);
      const go = page.getByRole('button', { name: /continue to log in/i });
      await expect(go).toBeVisible();
      await focusByTab(page, go);
      await page.keyboard.press('Enter');
      await page.waitForURL(KEYCLOAK, { timeout: 20000 });
    });

    test('the console holds the full error detail', async ({ page }) => {
      const messages: string[] = [];
      page.on('console', (m) => messages.push(m.text()));
      await withConfig(page, removeKeycloakUrl);
      await page.goto(`${BASE}/`);
      await expect(alertOf(page)).toBeVisible();
      await page.waitForTimeout(1000);
      expect(messages.some((m) => m.includes('keycloak.url')), `console was: ${JSON.stringify(messages)}`).toBe(true);
    });
  });

  test('T941-09 step 3: after the real restore, no banners and /login goes straight to Keycloak', async ({ page }) => {
    await page.goto(`${BASE}/`);
    await expect(alertOf(page)).toHaveCount(0);
    await expect(statusOf(page)).toHaveCount(0);
    await page.goto(`${BASE}/login`);
    await page.waitForURL(KEYCLOAK, { timeout: 20000 });
  });
});

async function focusByTab(page: Page, target: Locator) {
  for (let i = 0; i < 15; i++) {
    await page.keyboard.press('Tab');
    if (await target.evaluate((el) => el === document.activeElement)) return;
  }
  await expect(target).toBeFocused();
}
