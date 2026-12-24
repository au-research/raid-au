import { test, expect, Page } from '@playwright/test';

const PROD = process.env.SEARCH_PROD_URL ?? 'https://search.raid.org';
const LOOKUP_HOSTS = /pub\.orcid\.org|api\.ror\.org/;

const searchBox = (page: Page) => page.getByRole('textbox', { name: 'Search RAiDs' });

async function search(page: Page, text: string) {
  await page.goto(`${PROD}/`);
  await searchBox(page).fill(text);
  await searchBox(page).press('Enter');
}

test.describe('RAID-989: extra checks from the acceptance criteria and non-functional requirements', () => {
  test.describe.configure({ timeout: 90000 });

  test('T989-04 on a results page: lookups at once stay within 4', async ({ page }) => {
    const inFlight: Record<string, number> = { orcid: 0, ror: 0 };
    const highest: Record<string, number> = { orcid: 0, ror: 0 };
    const lookedUp = new Set<string>();
    await page.route(LOOKUP_HOSTS, async (route) => {
      const url = route.request().url();
      const key = url.includes('orcid') ? 'orcid' : 'ror';
      lookedUp.add(url);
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

    // A broad search gives a full page of result cards.
    await search(page, 'reef');
    await expect(page.getByRole('button', { name: /^View \d+ more/ }).first()).toBeVisible({ timeout: 20000 });
    await page.waitForTimeout(10000);
    await page.unrouteAll({ behavior: 'ignoreErrors' });

    console.log(`Distinct lookups: ${lookedUp.size}. Highest at once: ORCID ${highest.orcid}, ROR ${highest.ror}`);
    expect(lookedUp.size, 'lookups ran on the results page').toBeGreaterThan(0);
    expect(highest.orcid, 'highest ORCID lookups at once').toBeLessThanOrEqual(4);
    expect(highest.ror, 'highest ROR lookups at once').toBeLessThanOrEqual(4);
  });

  test('NFR: ORCID and ROR lookups send no credentials', async ({ page }) => {
    const checked: Array<{ url: string; headers: Record<string, string> }> = [];
    page.on('request', async (request) => {
      if (LOOKUP_HOSTS.test(request.url())) {
        checked.push({ url: request.url(), headers: await request.allHeaders() });
      }
    });

    await search(page, 'reef');
    await expect(page.getByRole('button', { name: /^View \d+ more/ }).first()).toBeVisible({ timeout: 20000 });
    await page.waitForTimeout(8000);

    console.log(`Lookups checked: ${checked.length}`);
    expect(checked.length, 'lookups ran').toBeGreaterThan(0);
    for (const { url, headers } of checked) {
      expect(headers['authorization'], `no Authorization header on ${url}`).toBeUndefined();
      expect(headers['cookie'], `no cookies on ${url}`).toBeUndefined();
    }
  });
});
