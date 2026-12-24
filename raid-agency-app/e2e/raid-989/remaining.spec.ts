import { test, expect, Page, Route } from '@playwright/test';

const DEMO = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';
const PROD = process.env.SEARCH_PROD_URL ?? 'https://search.raid.org';
const NESP_TITLE =
  'NESP TWQ Project 4.6 - Recommendations to maintain functioning of the Great Barrier Reef, 2018-2019 (UQ)';

const searchBox = (page: Page) => page.getByRole('textbox', { name: 'Search RAiDs' });

async function search(page: Page, site: string, text: string) {
  await page.goto(`${site}/`);
  await searchBox(page).fill(text);
  await searchBox(page).press('Enter');
}

test.describe('RAID-989: the remaining steps', () => {
  test.describe.configure({ timeout: 90000 });

  test('T989-01 step 3: the ROR display name is shown, not the acronym', async ({ page, request }) => {
    const rorId = '038sjwq14'; // ARDC, on the demo RAiD 10.82989/789e5cd3
    const response = await request.get(`https://api.ror.org/v2/organizations/${rorId}`);
    expect(response.ok(), 'ROR API responded').toBeTruthy();
    const record = (await response.json()) as { names?: Array<{ value: string; types: string[] }> };
    const display = record.names?.find((n) => n.types.includes('ror_display'))?.value ?? '';
    const acronym = record.names?.find((n) => n.types.includes('acronym'))?.value ?? '';
    console.log(`ROR display name "${display}", acronym "${acronym}"`);
    expect(display, 'the ROR record has a display name').not.toBe('');

    await search(page, DEMO, '10.82989/789e5cd3');
    await expect(page.getByText(display).first()).toBeVisible({ timeout: 20000 });
    if (acronym) {
      await expect(page.getByText(acronym, { exact: true })).toHaveCount(0);
    }
  });

  test('T989-03 step 3: expanding, collapsing and scrolling never repeats a lookup', { tag: '@solo' }, async ({ page }) => {
    const counts = new Map<string, number>();
    // Count only lookups that completed. A lookup cancelled or failed under load is not a repeat.
    page.on('response', (response) => {
      const match = response
        .url()
        .match(/pub\.orcid\.org\/v3\.0\/([^/]+)\/person|api\.ror\.org\/v2\/organizations\/([^/?]+)/);
      if (match && response.ok()) {
        const id = match[1] ?? match[2];
        counts.set(id, (counts.get(id) ?? 0) + 1);
      }
    });

    await search(page, PROD, `"${NESP_TITLE}"`);
    await expect(page.getByText('People (31)', { exact: true })).toBeVisible({ timeout: 20000 });
    await page.waitForTimeout(3000);

    const more = page.getByRole('button', { name: 'View 29 more people' });
    const fewer = page.getByRole('button', { name: /show fewer/i }).first();
    await more.click();
    await page.waitForTimeout(3000);
    await fewer.click();
    await page.waitForTimeout(1000);
    await more.click();
    await page.waitForTimeout(2000);
    await page.mouse.wheel(0, 4000);
    await page.waitForTimeout(1000);
    await page.mouse.wheel(0, -4000);
    await page.waitForTimeout(3000);

    const repeated = [...counts].filter(([, n]) => n > 1);
    expect(counts.size, 'lookups happened').toBeGreaterThan(0);
    expect(repeated, `identifiers looked up more than once: ${JSON.stringify(repeated)}`).toEqual([]);
  });

  for (const [label, site] of [['demo', DEMO], ['production', PROD]] as const) {
    test(`T989-04 step 3: the ${label} config sets the lookup limit and the cache time`, async ({ request }) => {
      const response = await request.get(`${site}/app-config.json`);
      expect(response.ok()).toBeTruthy();
      const config = await response.json();

      const flat: Array<[string, unknown]> = [];
      const walk = (value: unknown, path: string) => {
        if (value && typeof value === 'object') {
          for (const [key, child] of Object.entries(value)) walk(child, path ? `${path}.${key}` : key);
        } else {
          flat.push([path, value]);
        }
      };
      walk(config, '');

      const interesting = flat.filter(([key]) => /concurr|cache|ttl|lifetime|minute|limit/i.test(key));
      console.log(`${label} config keys of interest:`, JSON.stringify(interesting));
      expect.soft(interesting.length, 'a concurrency or cache setting exists').toBeGreaterThan(0);
      const concurrency = interesting.find(([key]) => /concurr/i.test(key));
      if (concurrency) {
        expect.soft(Number(concurrency[1]), 'concurrency limit').toBe(4);
      const cache = interesting.find(([key]) => /cache/i.test(key));
      expect.soft(Number(cache?.[1]), 'cache lifetime in minutes').toBe(60);
      }
    });
  }

  // Evidence for the question to Abdul: what an organisation shows when ROR fails.
  const rorFailures: Array<[string, (route: Route) => Promise<void>]> = [
    ['blocked', (route) => route.abort('failed')],
    ['404', (route) => route.fulfill({ status: 404, contentType: 'application/json', body: '{}' })],
  ];
  for (const [label, handler] of rorFailures) {
    test(`T989-02 step 2 diagnostic: organisations when ROR is ${label}`, async ({ page }) => {
      await page.route(/api\.ror\.org/, handler);
      await search(page, DEMO, 'CMIP6');
      await expect(page.getByText(/RAiDs? found\./).first()).toBeVisible({ timeout: 20000 });
      await page.waitForTimeout(4000);
      const body = await page.locator('body').innerText();
      const at = body.indexOf('Organisations (5)');
      console.log(`\n--- ROR ${label} ---\n${body.slice(at, at + 420)}\n--- END ---`);
      await page.unrouteAll({ behavior: 'ignoreErrors' });
    });
  }
});