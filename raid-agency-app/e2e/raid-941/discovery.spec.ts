import { test, expect, Page } from '@playwright/test';

const BASE = process.env.RAID_APP_URL ?? 'https://app.test.raid.org.au';

type Config = Record<string, any>;

// Read the real config at run time, change it in memory and hand it to the app.
// Nothing is changed in the real bucket.
async function withConfig(page: Page, mutate: (cfg: Config) => void) {
  await page.route('**/app-config.json*', async (route) => {
    const response = await route.fetch();
    const cfg = (await response.json()) as Config;
    mutate(cfg);
    await route.fulfill({ response, json: cfg });
  });
}

function leafKeys(obj: any, prefix = ''): string[] {
  if (obj === null || typeof obj !== 'object') return [prefix];
  return Object.entries(obj).flatMap(([k, v]) => leafKeys(v, prefix ? `${prefix}.${k}` : k));
}

async function report(page: Page, label: string) {
  await page.waitForTimeout(4000);
  const alerts = await page.getByRole('alert').allInnerTexts();
  const statuses = await page.getByRole('status').allInnerTexts();
  const buttons = await page.getByRole('button').allInnerTexts();
  const navCount = await page.getByRole('navigation').count();
  const body = (await page.locator('body').innerText()).trim();
  console.log(`\n=== ${label} ===`);
  console.log('role=alert   :', JSON.stringify(alerts));
  console.log('role=status  :', JSON.stringify(statuses));
  console.log('buttons      :', JSON.stringify(buttons));
  console.log('navigation # :', navCount);
  console.log('body length  :', body.length);
  console.log('body start   :', body.slice(0, 400).replace(/\n+/g, ' | '));
}

test.describe.configure({ timeout: 90000 });

test('RAID-941 discovery: the real config and the banners', async ({ page, request }) => {
  const res = await request.get(`${BASE}/app-config.json`);
  console.log('\n=== REAL CONFIG KEYS (no values) ===');
  console.log('status', res.status());
  if (res.ok()) console.log(leafKeys(await res.json()).join('\n'));

  await page.goto(`${BASE}/`);
  await report(page, 'normal load (not signed in)');
});

test('RAID-941 discovery: keycloak.url missing (blocking)', async ({ page }) => {
  await withConfig(page, (cfg) => { delete cfg.keycloak?.url; });
  await page.goto(`${BASE}/`);
  await report(page, 'keycloak.url removed');
});

test('RAID-941 discovery: keycloak.url and apiBaseUrl missing', async ({ page }) => {
  await withConfig(page, (cfg) => { delete cfg.keycloak?.url; delete cfg.apiBaseUrl; });
  await page.goto(`${BASE}/`);
  await report(page, 'keycloak.url and apiBaseUrl removed');
});

test('RAID-941 discovery: apiBaseUrl without https', async ({ page }) => {
  await withConfig(page, (cfg) => { cfg.apiBaseUrl = String(cfg.apiBaseUrl).replace('https://', ''); });
  await page.goto(`${BASE}/`);
  await report(page, 'apiBaseUrl without https://');
});

test('RAID-941 discovery: config is invalid JSON', async ({ page }) => {
  await page.route('**/app-config.json*', (r) =>
    r.fulfill({ status: 200, contentType: 'application/json', body: '{ a: 1, }' }));
  await page.goto(`${BASE}/`);
  await report(page, 'invalid JSON');
});

test('RAID-941 discovery: config returns 404', async ({ page }) => {
  await page.route('**/app-config.json*', (r) => r.fulfill({ status: 404 }));
  await page.goto(`${BASE}/`);
  await report(page, 'config 404');
});

test('RAID-941 discovery: services.orcid missing (warning)', async ({ page }) => {
  await withConfig(page, (cfg) => { delete cfg.services?.orcid; });
  await page.goto(`${BASE}/`);
  await report(page, 'services.orcid removed, /');
  await page.goto(`${BASE}/login`);
  await report(page, 'services.orcid removed, /login');
});

test('RAID-941 discovery: services.staticProd without https (warning)', async ({ page }) => {
  await withConfig(page, (cfg) => { if (cfg.services) cfg.services.staticProd = 'static.prod.raid.org.au'; });
  await page.goto(`${BASE}/`);
  await report(page, 'services.staticProd without https://');
});

test('RAID-941 discovery: app block missing (warning)', async ({ page }) => {
  await withConfig(page, (cfg) => { delete cfg.app; });
  await page.goto(`${BASE}/`);
  await report(page, 'app block removed');
});

test('RAID-941 discovery: plain /login with no changes', async ({ page }) => {
  await page.goto(`${BASE}/login`);
  await page.waitForTimeout(5000);
  console.log('\n=== /login, unchanged ===');
  console.log('final URL:', page.url());
  expect(page.url().length).toBeGreaterThan(0);
});
