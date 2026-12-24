import { test, expect } from '@playwright/test';

const SITE = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';

test.describe('RAID-991: hosting of the search site (demo)', () => {
  test('T991-01: site is served over HTTPS and http redirects', async ({ page, request }) => {
    await test.step('The https site loads with no certificate error', async () => {
      const response = await page.goto(`${SITE}/`);
      expect(response?.ok()).toBeTruthy();
    });

    await test.step('The http address redirects to https', async () => {
      const httpUrl = SITE.replace('https://', 'http://');
      const response = await request.get(`${httpUrl}/`, { maxRedirects: 0 });
      expect([301, 302, 307, 308]).toContain(response.status());
      expect(response.headers()['location']).toMatch(/^https:\/\//);
    });
  });

  test('T991-02: runtime config is served and holds no secrets', async ({ request }) => {
    const response = await request.get(`${SITE}/app-config.json`);

    await test.step('The file loads', async () => {
      expect(response.ok()).toBeTruthy();
    });

    const text = await response.text();

    await test.step('It points at the demo API (T991-07)', async () => {
      expect(text).toContain('api.demo.raid.org');
    });

    await test.step('It contains no secrets', async () => {
      expect(text).not.toMatch(/secret|password|token|api[_-]?key/i);
    });

    await test.step('It is not cached', async () => {
      expect(response.headers()['cache-control'] ?? '').toContain('no-cache');
    });
  });

  test('T991-04: security and cache headers are present', async ({ request }) => {
    const response = await request.get(`${SITE}/`);
    const headers = response.headers();

    expect.soft(headers['strict-transport-security'], 'HSTS').toBeTruthy();
    expect.soft((headers['x-frame-options'] ?? '').toUpperCase(), 'X-Frame-Options').toBe('DENY');
    expect.soft(headers['x-content-type-options'], 'X-Content-Type-Options').toBe('nosniff');
    expect.soft(headers['referrer-policy'], 'Referrer-Policy').toBeTruthy();
    expect.soft(headers['cache-control'] ?? '', 'index.html Cache-Control').toContain('no-cache');

    test.info().annotations.push({
      type: 'known gap',
      description: 'There is no Content-Security-Policy header yet (recorded on the ticket).',
    });
  });

  test('T991-04: asset files are cached for a year', async ({ page }) => {
    const assets: string[] = [];
    page.on('response', (response) => {
      if (new URL(response.url()).pathname.startsWith('/assets/')) {
        assets.push(response.headers()['cache-control'] ?? '');
      }
    });

    await page.goto(`${SITE}/`);
    await page.waitForLoadState('networkidle');

    expect(assets.length, 'at least one /assets/ file was loaded').toBeGreaterThan(0);
    for (const cacheControl of assets) {
      expect(cacheControl).toContain('max-age=31536000');
      expect(cacheControl).toContain('immutable');
    }
  });

  test('T991-05: a missing path returns an error, not the home page', async ({ request }) => {
    const response = await request.get(`${SITE}/nope`, { maxRedirects: 0 });
    expect([403, 404]).toContain(response.status());
  });
});

  test('T991-03: search from the site has no CORS error', async ({ page }) => {
    const consoleErrors: string[] = [];
    page.on('console', (message) => {
      if (message.type() === 'error') {
        consoleErrors.push(message.text());
      }
    });

    await page.goto(`${SITE}/`);
    const searchBox = page.getByRole('textbox', { name: 'Search RAiDs' });

    // Start listening for the API call before the search is submitted.
    const apiResponse = page.waitForResponse(
      (response) =>
        response.url().includes('api.demo.raid.org') && response.request().method() !== 'OPTIONS',
    );

    await test.step('Run a search for coral', async () => {
      await searchBox.fill('coral');
      await searchBox.press('Enter');
    });

    const response = await apiResponse;

    await test.step('The API call succeeds', async () => {
      expect(response.ok()).toBeTruthy();
    });

    await test.step('The API allows the site origin', async () => {
      const allowed = response.headers()['access-control-allow-origin'] ?? '';
      expect(allowed === '*' || allowed === new URL(SITE).origin, `allow-origin was "${allowed}"`).toBeTruthy();
    });

    await test.step('There are no CORS errors in the console', async () => {
      expect(consoleErrors.filter((text) => /CORS|Access-Control/i.test(text))).toEqual([]);
    });
  });