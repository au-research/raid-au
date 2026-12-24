import { test, expect, Page } from '@playwright/test';

// Read-only checks against production search data, from the developer's RAID-989 notes.
// Search writes nothing, so this is safe on production. Do not repeat the run many times:
// each run makes about 40 ORCID and ROR lookups from your IP address.
const SITE = process.env.SEARCH_PROD_URL ?? 'https://search.raid.org';
const LOOKUP_HOSTS = /pub\.orcid\.org|api\.ror\.org/;
const API_HOSTS = /api\.[a-z]+\.raid\.org/;

const MANY_RAID = '10.82210/e68f5590'; // 31 people and 9 organisations
const ISNI_RAID = '10.26312/d4583bb0'; // one ISNI contributor
const NESP_TITLE =
  'NESP TWQ Project 4.6 - Recommendations to maintain functioning of the Great Barrier Reef, 2018-2019 (UQ)';
const ORCID_TEXT = /^\d{4}-\d{4}-\d{4}-\d{3}[\dX]$/;

const searchBox = (page: Page) => page.getByRole('textbox', { name: 'Search RAiDs' });

async function search(page: Page, text: string) {
  await page.goto(`${SITE}/`);
  await searchBox(page).fill(text);
  await searchBox(page).press('Enter');
}

test.describe('RAID-989: production examples from the developer notes (read-only)', () => {
  test.describe.configure({ timeout: 90000 });

  test('T989-01: names load in without moving the identifier lines', async ({ page }) => {
    // Hold every lookup for 2.5 seconds, then let it through.
    await page.route(LOOKUP_HOSTS, async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 2500));
      await route.continue().catch(() => {});
    });
    await search(page, 'arms trade');
    await expect(page.getByText('Australia and the Arms Trade Treaty').first()).toBeVisible({ timeout: 20000 });

    const identifier = page.getByText(ORCID_TEXT).first();
    await expect(identifier).toBeVisible({ timeout: 20000 });
    const before = await identifier.boundingBox();

    await page.waitForTimeout(5000); // the held lookups finish and the names appear
    const after = await identifier.boundingBox();
    expect(Math.abs((after?.y ?? 0) - (before?.y ?? 0)), 'identifier line moved by (pixels)').toBeLessThan(2);
    await page.unrouteAll({ behavior: 'ignoreErrors' });
  });

  test('T989-05: View more people opens in place and Show fewer collapses', async ({ page }) => {
    await search(page, `"${NESP_TITLE}"`);
    await expect(page.getByText('People (31)', { exact: true })).toBeVisible({ timeout: 20000 });
    await expect(page.getByText('Organisations (9)', { exact: true })).toBeVisible();

    await page.evaluate(() => {
      (window as unknown as { __kept: boolean }).__kept = true;
    });
    let searches = 0;
    page.on('request', (request) => {
      if (API_HOSTS.test(request.url())) searches++;
    });

    await page.getByRole('button', { name: 'View 29 more people' }).click();
    await page.waitForTimeout(1500);
    expect(searches, 'API requests while expanding').toBe(0);
    const kept = await page.evaluate(() => (window as unknown as { __kept?: boolean }).__kept);
    expect(kept, 'the page was not reloaded').toBe(true);

    await page.getByRole('button', { name: /show fewer/i }).first().click();
    await expect(page.getByRole('button', { name: 'View 29 more people' })).toBeVisible();
  });

  test('T989-06 and T989-04: the handle shows everyone, with at most 4 lookups at once', async ({ page }) => {
    const inFlight: Record<string, number> = { orcid: 0, ror: 0 };
    const highest: Record<string, number> = { orcid: 0, ror: 0 };
    await page.route(LOOKUP_HOSTS, async (route) => {
      const key = route.request().url().includes('orcid') ? 'orcid' : 'ror';
      inFlight[key]++;
      highest[key] = Math.max(highest[key], inFlight[key]);
      try {
        const response = await route.fetch();
        await route.fulfill({ response });
      } catch {
        // The test may end while a lookup is still running.
      } finally {
        inFlight[key]--;
      }
    });

    await search(page, MANY_RAID);
    await expect(page.getByText('People (31)', { exact: true })).toBeVisible({ timeout: 20000 });
    await expect(page.getByText('Organisations (9)', { exact: true })).toBeVisible();
    await expect.soft(page.getByText('Treated as a RAiD handle.')).toBeVisible();
    // The full view has no "View more" buttons because everyone is already shown.
    await expect(page.getByRole('button', { name: /^View \d+ more/ })).toHaveCount(0);

    await page.waitForTimeout(8000);
    await page.unrouteAll({ behavior: 'ignoreErrors' });
    console.log(`Highest lookups at once: ORCID ${highest.orcid}, ROR ${highest.ror}`);
    expect(highest.orcid, 'ORCID lookups ran').toBeGreaterThan(0);
    expect(highest.orcid, 'highest ORCID lookups at once').toBeLessThanOrEqual(4);
    expect(highest.ror, 'highest ROR lookups at once').toBeLessThanOrEqual(4);
  });

  test('T989-07: an ISNI contributor shows 16 digits with no name lookup', async ({ page }) => {
    const hosts: string[] = [];
    page.on('request', (request) => {
      const host = new URL(request.url()).host;
      if (!/raid\.org/.test(host)) hosts.push(host);
    });

    await search(page, ISNI_RAID);
    await expect(page.getByText(/ISNI\s\d{4}\s\d{4}\s\d{4}\s\d{3}[\dX]/).first()).toBeVisible({ timeout: 20000 });
    await page.waitForTimeout(4000);
    console.log('Outside hosts called:', [...new Set(hosts)].join(', '));
    expect(hosts.filter((host) => /isni/i.test(host)), 'requests to an ISNI host').toEqual([]);

    // Printed so the icon labels can be used in a later test.
    const controls = await page
      .locator('button, a, [role="button"]')
      .evaluateAll((els) =>
        els
          .map((el) => (el.getAttribute('aria-label') || (el as HTMLElement).innerText || '').trim().replace(/\s+/g, ' '))
          .filter((text) => /isni|copy|open/i.test(text))
          .slice(0, 10),
      );
    console.log('Controls near the ISNI:', JSON.stringify(controls));

    const openIcon = page.getByLabel(/^Open ISNI /).first();
    console.log('ISNI open link:', await openIcon.getAttribute('href'), '| target:', await openIcon.getAttribute('target'));
    const [popup] = await Promise.all([
      page.context().waitForEvent('page', { timeout: 15000 }),
      openIcon.click(),
    ]);
    await popup.waitForURL(/isni\.org/, { timeout: 20000 });
    await popup.close();
  });
    test('T989-08: the ISNI open and copy icons work', async ({ page }) => {
    await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
    await search(page, ISNI_RAID);
    const copy = page.getByLabel(/^Copy ISNI /);
    await expect(copy.first()).toBeVisible({ timeout: 20000 });
    const shown = ((await copy.first().getAttribute('aria-label')) ?? '').replace(/^Copy ISNI /, '');

    await copy.first().click();
    const copied = await page.evaluate(() => navigator.clipboard.readText());
    console.log(`ISNI shown "${shown}", copied "${copied}"`);
    expect(copied.replace(/\s/g, '')).toBe(shown.replace(/\s/g, ''));
    expect(copied.replace(/\s/g, '')).toMatch(/^\d{15}[\dX]$/);
  });
});