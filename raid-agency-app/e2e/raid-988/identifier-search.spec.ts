import { test, expect, Page, Request } from '@playwright/test';

const SITE = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';
const IDENTIFIER_PARAMS = ['orcid', 'ror', 'doi', 'raid', 'relatedRaid'];

// Public sample identifiers. Set the environment variables to use other values.
const ORCID = process.env.ORCID_ON_DEMO ?? '0000-0002-1825-0097';
const ROR = process.env.ROR_URL_ON_DEMO ?? 'https://ror.org/038sjwq14';
const rorId = ROR.split('/').pop() ?? '';

// Handles are recognised only for known prefixes. On demo these include 10.82841 and 10.82989.
const KNOWN_RAID = '10.82989/789e5cd3';
const MISSING_RAID = '10.82989/doesnotexist';

const searchBox = (page: Page) => page.getByRole('textbox', { name: 'Search RAiDs' });
const isApi = (url: string) => url.includes('api.demo.raid.org');

// Searches for text and returns the API request that carried it.
async function searchFor(page: Page, text: string, match: RegExp) {
  const apiRequest = page.waitForRequest(
    (request) => isApi(request.url()) && match.test(decodeURIComponent(request.url())),
  );
  await searchBox(page).fill(text);
  await searchBox(page).press('Enter');
  return apiRequest;
}

// Counts the API requests made while an action runs.
async function countApiRequestsDuring(page: Page, action: () => Promise<void>) {
  let count = 0;
  const onRequest = (request: Request) => {
    if (isApi(request.url())) count++;
  };
  page.on('request', onRequest);
  await action();
  await page.waitForTimeout(1500);
  page.off('request', onRequest);
  return count;
}

// Prints what the page shows, to copy wording from the terminal.
async function showPageText(page: Page, label: string) {
  const text = (await page.locator('body').innerText()).replace(/\n{2,}/g, '\n').slice(0, 800);
  console.log(`\n--- PAGE TEXT: ${label} ---\n${text}\n--- END ---`);
}

function expectOnlyParam(params: URLSearchParams, only: string) {
  for (const name of ['q', ...IDENTIFIER_PARAMS]) {
    if (name !== only) {
      expect(params.has(name), `${name} should not be sent`).toBe(false);
    }
  }
}

test.describe('RAID-988: search by keyword or identifier (demo)', () => {
  test('T988-01: a keyword search sends only the keyword', async ({ page }) => {
    await page.goto(`${SITE}/`);

    const apiRequest = page.waitForRequest(
      (request) => isApi(request.url()) && /coral/i.test(request.url()),
    );

    await test.step('Search for coral reef', async () => {
      const box = searchBox(page);
      await box.fill('coral reef');
      await box.press('Enter');
    });

    const request = await apiRequest;
    const params = new URL(request.url()).searchParams;

    await test.step('The request carries the keyword', async () => {
      expect(params.get('q'), `request was ${request.url()}`).toBe('coral reef');
    });

    await test.step('No identifier parameters are sent', async () => {
      for (const name of IDENTIFIER_PARAMS) {
        expect(params.has(name), `${name} should not be sent`).toBe(false);
      }
    });

    await test.step('Results appear for the keyword', async () => {
      await expect(page.getByText(/^\d+ RAiDs?$/).first()).toBeVisible({ timeout: 15000 });
      await expect(page.getByText(/^Showing/).first()).toBeVisible();
    });

    await test.step('The page does not mention RAiD Discovery', async () => {
      await expect(page.locator('body')).not.toContainText('RAiD Discovery');
      await expect(page).not.toHaveTitle(/RAiD Discovery/);
    });
  });

  test('T988-01 (paging): Show more adds results until all are shown', async ({ page }) => {
    await page.goto(`${SITE}/`);

    const showMore = page.getByRole('button', { name: /^Show \d+ more$/ });
    const status = page.getByText(/^Showing/).first();

    await test.step('Search for research', async () => {
      await searchBox(page).fill('research');
      await page.getByRole('button', { name: 'Search' }).click();
      await expect(status).toBeVisible({ timeout: 15000 });
    });

    await test.step('The first page offers 25 more', async () => {
      await expect(page.getByRole('button', { name: 'Show 25 more' })).toBeVisible();
    });

    const labels: string[] = [];
    await test.step('Keep clicking Show more until the button is gone', async () => {
      let clicks = 0;
      while ((await showMore.count()) > 0 && clicks < 10) {
        labels.push((await showMore.first().innerText()).trim());
        const previous = await status.innerText();
        await showMore.first().click();
        await expect(status).not.toHaveText(previous, { timeout: 15000 });
        clicks++;
      }
      expect(clicks, 'Show more was clicked at least once').toBeGreaterThan(0);
    });

    await test.step('Each click adds at most 25, and the last one clears the button', async () => {
      for (const label of labels) {
        expect(Number(label.match(/\d+/)?.[0])).toBeLessThanOrEqual(25);
      }
      await expect(showMore).toHaveCount(0);
      await expect(page.getByText(/^Showing all/)).toBeVisible();
    });
  });

  test('T988-02: the sort notice is shown and there is no sort control', async ({ page }) => {
    await page.goto(`${SITE}/`);
    await searchBox(page).fill('research');
    await page.getByRole('button', { name: 'Search' }).click();
    await expect(page.getByText(/^Showing/).first()).toBeVisible({ timeout: 15000 });

    await expect(page.getByText('Oldest update first. Sorting is not available yet.')).toBeVisible();
    await expect(page.getByRole('combobox', { name: /sort/i })).toHaveCount(0);
    // Not yet confirmed on a results page, so a soft check.
    await expect.soft(page.getByText(/^Coverage:/)).toBeVisible();
  });

  test('T988-03: an ORCID iD is searched as an ORCID iD', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const request = await searchFor(page, ORCID, new RegExp(ORCID));
    const params = new URL(request.url()).searchParams;

    await test.step('The orcid parameter carries the iD and nothing else is sent', async () => {
      expect(params.get('orcid'), `request was ${request.url()}`).toContain(ORCID);
      expectOnlyParam(params, 'orcid');
    });
    await test.step('The page says it was treated as an ORCID iD', async () => {
      await expect(page.getByText('Treated as an ORCID iD.')).toBeVisible({ timeout: 15000 });
    });
    await test.step('A keyword fallback is offered', async () => {
      await expect(page.getByRole('button', { name: /search as keyword instead/i })).toBeVisible();
    });
  });

  test('T988-04: a ROR link is searched as a ROR ID', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const request = await searchFor(page, ROR, new RegExp(rorId, 'i'));
    const params = new URL(request.url()).searchParams;

    await test.step('The ror parameter carries the link and nothing else is sent', async () => {
      expect(params.get('ror'), `request was ${request.url()}`).toContain(rorId);
      expectOnlyParam(params, 'ror');
    });
    await test.step('The page says it was treated as a ROR ID', async () => {
      await expect(page.getByText('Treated as a ROR ID.')).toBeVisible({ timeout: 15000 });
    });
  });

  test('T988-05: a DOI is searched as a DOI', async ({ page }) => {
    await page.goto(`${SITE}/`);

    const apiRequest = page.waitForRequest(
      (request) => isApi(request.url()) && /10\.1000/.test(decodeURIComponent(request.url())),
    );

    await test.step('Search for the DOI 10.1000/182', async () => {
      const box = searchBox(page);
      await box.fill('10.1000/182');
      await box.press('Enter');
    });

    await test.step('The page says it was treated as a DOI', async () => {
      await expect(page.getByText('Treated as a DOI.')).toBeVisible({ timeout: 15000 });
    });

    await test.step('Only the doi parameter is sent', async () => {
      const request = await apiRequest;
      const params = new URL(request.url()).searchParams;
      expect(params.get('doi'), `request was ${request.url()}`).toContain('10.1000/182');
      expectOnlyParam(params, 'doi');
    });

    await test.step('The empty-state message explains what to do', async () => {
      await expect(page.getByText(/No open-access RAiD lists this identifier/)).toBeVisible();
    });
  });

  for (const [label, text] of [
    ['a bare handle', KNOWN_RAID],
    ['an https://raid.org link', `https://raid.org/${KNOWN_RAID}`],
  ] as const) {
    test(`T988-06: ${label} opens the RAiD directly`, async ({ page }) => {
      await page.goto(`${SITE}/`);
      const urls: string[] = [];
      page.on('request', (request) => {
        if (isApi(request.url())) urls.push(request.url());
      });
      await searchBox(page).fill(text);
      await searchBox(page).press('Enter');

      await expect(page.getByText('Treated as a RAiD handle.')).toBeVisible({ timeout: 15000 });
      expect(urls.some((u) => u.includes(`/raid/${KNOWN_RAID}`)), `requests were ${urls.join(' | ')}`).toBe(true);
      expect(urls.filter((u) => /[?&](doi|q)=/.test(u)), 'no DOI or keyword search').toEqual([]);
      await showPageText(page, label);
    });
  }

  for (const [label, text] of [
    ['a bare handle', MISSING_RAID],
    ['an https://raid.org link', `https://raid.org/${MISSING_RAID}`],
  ] as const) {
    test(`T988-07: ${label} that does not exist says so`, async ({ page }) => {
      await page.goto(`${SITE}/`);
      const urls: string[] = [];
      page.on('request', (request) => {
        if (isApi(request.url())) urls.push(request.url());
      });
      await searchBox(page).fill(text);
      await searchBox(page).press('Enter');

      await expect(page.getByText('Treated as a RAiD handle.')).toBeVisible({ timeout: 15000 });
      // The label appears before the lookup runs, so wait for the answer before checking the requests.
      await expect(page.getByText(/not found|embargoed|not yet harvested/i).first()).toBeVisible({ timeout: 20000 });
      expect(urls.some((u) => u.includes(`/raid/${MISSING_RAID}`)), `requests were ${urls.join(' | ')}`).toBe(true);
      expect(urls.filter((u) => /[?&](doi|q)=/.test(u)), 'no DOI or keyword search').toEqual([]);
      await showPageText(page, label);
    });
  }

  test('T988-08: an identifier plus a keyword searches by both', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const request = await searchFor(page, `${ROR} climate`, /climate/i);
    const params = new URL(request.url()).searchParams;

    expect(params.get('q'), `request was ${request.url()}`).toBe('climate');
    expect(params.get('ror') ?? '').toContain(rorId);
    await expect(page.getByText(/narrowed by the keyword climate/)).toBeVisible({ timeout: 15000 });
  });

  test('T988-08: two identifiers together are rejected without a search', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const sent = await countApiRequestsDuring(page, async () => {
      await searchBox(page).fill(`${ROR} ${ORCID}`);
      await searchBox(page).press('Enter');
    });
    expect(sent, 'API requests sent').toBe(0);
    await expect(page.getByText(/Only one identifier can be used at a time/)).toBeVisible();
  });

  const invalidInputs: Array<[string, string, RegExp]> = [
    ['an ORCID iD with a wrong check digit', '0000-0002-1825-0098', /does not pass its check digit/],
    ['an unclosed quotation mark', '"coral reef', /quotation mark is not closed/],
    ['text over 200 characters', 'a'.repeat(201), /up to 200 characters.*201/],
  ];
  for (const [label, text, message] of invalidInputs) {
    test(`T988-09: ${label} is rejected without a search`, async ({ page }) => {
      await page.goto(`${SITE}/`);
      const sent = await countApiRequestsDuring(page, async () => {
        await searchBox(page).fill(text);
        await searchBox(page).press('Enter');
      });
      expect(sent, 'API requests sent').toBe(0);
      await expect(page.getByText(message)).toBeVisible();
    });
  }

  test('T988-09: text of exactly 200 characters is searched', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const request = await searchFor(page, 'a'.repeat(200), /aaaaaaaaaa/);
    expect(new URL(request.url()).searchParams.get('q')).toBe('a'.repeat(200));
  });

  test('T988-10: the address can carry the search, and extra parameters are ignored', async ({ page }) => {
    await page.goto(`${SITE}/?q=coral+reef`);
    const status = page.getByText(/^Showing/).first();
    await expect(status).toBeVisible({ timeout: 15000 });
    const first = await status.innerText();

    await page.goto(`${SITE}/?q=coral+reef&foo=bar`);
    await expect(status).toBeVisible({ timeout: 15000 });
    expect(await status.innerText()).toBe(first);
  });
});