import { test, expect, Page } from '@playwright/test';

const SITE = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';
const ORCID_HOST = /pub\.orcid\.org/;
const LOOKUP_HOSTS = /pub\.orcid\.org|api\.ror\.org/;

// A stable demo record: the CMIP6 RAiD has one person and five organisations.
const ORCID_ID = '0009-0000-9306-3120';
const ROR_ID = 'ror.org/04frnva71';
// A demo RAiD with one person and one organisation, found by its handle.
const KNOWN_RAID = '10.82989/789e5cd3';

const searchBox = (page: Page) => page.getByRole('textbox', { name: 'Search RAiDs' });

async function searchFor(page: Page, term: string) {
  await page.goto(`${SITE}/`);
  await searchBox(page).fill(term);
  await page.getByRole('button', { name: 'Search' }).click();
  await expect(page.getByText(/RAiDs? found\./).first()).toBeVisible({ timeout: 20000 });
}

test.describe('RAID-989: result cards show people and organisation names (demo)', () => {
  test('T989-01: names arrive after a delay without moving the card', async ({ page }) => {
    const sentCredentials: string[] = [];
    page.on('request', (request) => {
      if (LOOKUP_HOSTS.test(request.url()) && request.headers()['authorization']) {
        sentCredentials.push(request.url());
      }
    });
    // Hold every lookup for 2.5 seconds, then let it through.
    await page.route(LOOKUP_HOSTS, async (route) => {
      await new Promise((resolve) => setTimeout(resolve, 2500));
      await route.continue().catch(() => {});
    });

    await searchFor(page, 'CMIP6');
    const orgHeading = page.getByText(/^Organisations \(\d+\)$/).first();
    await expect(orgHeading).toBeVisible();
    const before = await orgHeading.boundingBox();

    await test.step('The person name appears once the lookup returns', async () => {
      await expect(page.getByText('Steffen Weidenhaus').first()).toBeVisible({ timeout: 20000 });
    });

    await test.step('The rest of the card has not moved', async () => {
      const after = await orgHeading.boundingBox();
      expect(Math.abs((after?.y ?? 0) - (before?.y ?? 0)), 'vertical movement in pixels').toBeLessThan(2);
    });

    await test.step('No credentials are sent to ORCID or ROR', async () => {
      expect(sentCredentials).toEqual([]);
    });

    await page.unrouteAll({ behavior: 'ignoreErrors' });
  });

  test('T989-02: if ORCID fails, the iD stays and the name is unavailable', async ({ page }) => {
    await page.route(ORCID_HOST, (route) => route.abort('failed'));
    await searchFor(page, 'CMIP6');
    await expect(page.getByText('Name unavailable').first()).toBeVisible({ timeout: 20000 });
    await expect(page.getByText(ORCID_ID).first()).toBeVisible();
  });

  test('T989-02: if ROR fails, the ROR ID stays and the card still works', async ({ page }) => {
    await page.route(/api\.ror\.org/, (route) => route.abort('failed'));
    await searchFor(page, 'CMIP6');
    await expect(page.getByText(ROR_ID).first()).toBeVisible({ timeout: 20000 });
    await expect(page.getByText(/^Organisations \(\d+\)$/).first()).toBeVisible();

    // Observation for the team: does the organisation name come from the ROR lookup?
        await expect(page.getByText('Name unavailable').first()).toBeVisible();
  });

  test('T989-02: an ORCID record with no public name shows name unavailable', async ({ page }) => {
    await page.route(ORCID_HOST, (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ name: null }) }),
    );
    await searchFor(page, 'CMIP6');
    await expect(page.getByText('Name unavailable').first()).toBeVisible({ timeout: 20000 });
    await expect(page.getByText(ORCID_ID).first()).toBeVisible();
  });

  test('T989-02: an ORCID 404 shows name unavailable', async ({ page }) => {
    await page.route(ORCID_HOST, (route) =>
      route.fulfill({ status: 404, contentType: 'application/json', body: '{}' }),
    );
    await searchFor(page, 'CMIP6');
    await expect(page.getByText('Name unavailable').first()).toBeVisible({ timeout: 20000 });
  });

  test('T989-03: one person in several cards is looked up once', async ({ page }) => {
    const hits: string[] = [];
    page.on('request', (request) => {
      if (request.url().includes(`/v3.0/${ORCID_ID}/`)) hits.push(request.url());
    });
    await searchFor(page, 'CMIP6');
    await expect(page.getByText('Steffen Weidenhaus').first()).toBeVisible({ timeout: 20000 });
    await page.waitForTimeout(3000);

    const cardsShowingThem = await page.getByText(ORCID_ID).count();
    expect(cardsShowingThem, 'cards that show this person').toBeGreaterThan(1);
    expect(hits, `ORCID lookups for ${ORCID_ID}`).toHaveLength(1);
  });

  test('T989-04: no more than 4 lookups run at the same time per service', async ({ page }) => {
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
        // The test may end while a lookup is still running. That is fine.
      } finally {
        inFlight[key]--;
      }
    });

    await searchFor(page, 'research');
    await page.waitForTimeout(8000);
    await page.unrouteAll({ behavior: 'ignoreErrors' });

    console.log(`Highest lookups at once: ORCID ${highest.orcid}, ROR ${highest.ror}`);
    expect(highest.orcid, 'ORCID lookups ran').toBeGreaterThan(0);
    expect(highest.orcid, 'highest ORCID lookups at once').toBeLessThanOrEqual(4);
    expect(highest.ror, 'highest ROR lookups at once').toBeLessThanOrEqual(4);
  });

  for (const [label, more] of [
    ['people', /^View \d+ more (people|person)$/],
    ['organisations', /^View \d+ more organisations?$/],
  ] as const) {
    test(`T989-05: View more ${label} shows the rest without a new search`, async ({ page }) => {
      await searchFor(page, 'research');
      const buttons = page.getByRole('button', { name: more });
      await expect(buttons.first()).toBeVisible();
      const before = await buttons.count();

      let searchesSent = 0;
      page.on('request', (request) => {
        if (request.url().includes('api.demo.raid.org')) searchesSent++;
      });

      await buttons.first().click();
      await page.waitForTimeout(1500);

      await test.step('The button is used up and no new search was made', async () => {
        expect(await buttons.count(), 'View more buttons left').toBe(before - 1);
        expect(searchesSent, 'API requests while expanding').toBe(0);
      });

      await test.step('Show fewer returns to two', async () => {
        const fewer = page.getByRole('button', { name: /show fewer/i });
        await expect.soft(fewer.first()).toBeVisible();
        if (await fewer.count()) {
          await fewer.first().click();
          await expect(buttons).toHaveCount(before);
        }
      });
    });
  }

  test('T989-06: a handle search shows the same card layout', async ({ page }) => {
    await page.goto(`${SITE}/`);
    await searchBox(page).fill(KNOWN_RAID);
    await searchBox(page).press('Enter');

    await expect(page.getByText('Treated as a RAiD handle.')).toBeVisible({ timeout: 15000 });
    await expect(page.getByText(`static.demo.raid.org.au/raids/${KNOWN_RAID}`)).toBeVisible({ timeout: 20000 });
    await expect(page.getByText(/^Person \(1\)$/)).toBeVisible();
    await expect(page.getByText(/^Organisation \(1\)$/)).toBeVisible();
    await expect(page.getByText('0009-0007-7956-4018').first()).toBeVisible();
    await expect(page.getByText('ror.org/038sjwq14').first()).toBeVisible();
  });

  // No RAiD on the demo site has an ISNI contributor yet, so this cannot run.
  test.fixme('T989-07: an ISNI contributor shows its 16 digits with no lookup', async () => {});

  test.describe('icons', () => {
    test.use({ permissions: ['clipboard-read', 'clipboard-write'] });

    for (const [label, id, registry] of [
      ['ORCID', ORCID_ID, 'orcid.org'],
      ['ROR', ROR_ID.replace('ror.org/', ''), 'ror.org'],
    ] as const) {
      test(`T989-08: the ${label} open and copy icons work`, async ({ page }) => {
        await searchFor(page, 'CMIP6');
        const shown = label === 'ORCID' ? id : `ror.org/${id}`;

        await test.step('Open goes to the registry page in a new tab', async () => {
          const [popup] = await Promise.all([
            page.context().waitForEvent('page'),
            page.getByLabel(new RegExp(`^Open ${shown.replace(/[.]/g, '\\.')}`)).first().click(),
          ]);
          await popup.waitForURL(new RegExp(`${registry.replace('.', '\\.')}/.*${id}`), { timeout: 20000 });
          await popup.close();
        });

        await test.step('Copy puts the identifier on the clipboard', async () => {
          await page.getByLabel(new RegExp(`^Copy ${shown.replace(/[.]/g, '\\.')}`)).first().click();
          const copied = await page.evaluate(() => navigator.clipboard.readText());
          console.log(`${label} copy gave: ${copied}`);
          expect(copied).toContain(id);
        });
      });
    }
  });
});