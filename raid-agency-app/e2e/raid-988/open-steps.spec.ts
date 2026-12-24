import { test, expect, Page, Response } from '@playwright/test';

// RAID-988 open steps that need no sign-in. Run against the demo search site.
const SITE = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';
const ORCID = process.env.ORCID_ON_DEMO ?? '0000-0002-1825-0097';
const ROR = process.env.ROR_URL_ON_DEMO ?? 'https://ror.org/038sjwq14';
const rorId = ROR.split('/').pop() ?? '';
const KNOWN_RAID = '10.82989/789e5cd3';
const MISSING_RAID = '10.82989/doesnotexist';

const searchBox = (page: Page) => page.getByRole('textbox', { name: 'Search RAiDs' });
const isApi = (url: string) => url.includes('api.demo.raid.org');

async function show(page: Page, label: string) {
  const text = (await page.locator('body').innerText()).replace(/\n{2,}/g, '\n').slice(0, 800);
  console.log(`\n--- PAGE TEXT: ${label} ---\n${text}\n--- END ---`);
}

// Collects every string value found under any key that matches the pattern.
function valuesUnder(node: unknown, keyPattern: RegExp, out: string[] = [], inside = false): string[] {
  if (typeof node === 'string') {
    if (inside) out.push(node);
  } else if (Array.isArray(node)) {
    node.forEach((n) => valuesUnder(n, keyPattern, out, inside));
  } else if (node && typeof node === 'object') {
    for (const [k, v] of Object.entries(node)) valuesUnder(v, keyPattern, out, inside || keyPattern.test(k));
  }
  return out;
}

test.describe('RAID-988 open steps (demo)', () => {
  test('T988-02 steps 2 and 3: the coverage line matches the API response', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const searchResponse = page.waitForResponse(
      (r) => isApi(r.url()) && /[?&]q=/.test(r.url()) && r.status() === 200,
    );
    await searchBox(page).fill('research');
    await searchBox(page).press('Enter');
    const res = await searchResponse;
    const body = await res.json();
    console.log('\nAPI top-level keys:', Object.keys(body));
    console.log('API "sources" value:', JSON.stringify(body.sources ?? body.meta?.sources ?? '(not found)').slice(0, 600));

    await expect(page.getByText(/^Showing/).first()).toBeVisible({ timeout: 15000 });
    const coverage = page.getByText(/^Coverage:/);
    await expect(coverage, 'coverage line is shown').toBeVisible();
    const line = await coverage.first().innerText();
    console.log('Coverage line:', line);

    const names = valuesUnder(body.sources ?? body.meta?.sources ?? body, /included/i).filter(
      (s) => s.length > 2 && s.length < 80 && !/^https?:|^\d{4}-/.test(s),
    );
    console.log('Names found in the API response:', names);
    expect(names.length, 'the API response lists at least one agency').toBeGreaterThan(0);
    for (const name of names) {
      expect.soft(line, `coverage line should name "${name}"`).toContain(name);
    }
  });

  test('T988-03 step 3: a full ORCID URL gives the same search as the bare iD', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const req = page.waitForRequest((r) => isApi(r.url()) && r.url().includes(ORCID));
    await searchBox(page).fill(`https://orcid.org/${ORCID}`);
    await searchBox(page).press('Enter');
    const params = new URL((await req).url()).searchParams;
    expect(params.get('orcid')).toContain(ORCID);
    expect(params.has('q')).toBe(false);
    await expect(page.getByText('Treated as an ORCID iD.')).toBeVisible({ timeout: 15000 });
  });

  test('T988-03 steps 4 and 5: keyword fallback is used and survives a reload', async ({ page }) => {
    await page.goto(`${SITE}/`);
    await searchBox(page).fill(ORCID);
    await searchBox(page).press('Enter');
    await expect(page.getByText('Treated as an ORCID iD.')).toBeVisible({ timeout: 15000 });

    const req = page.waitForRequest((r) => isApi(r.url()) && /[?&]q=/.test(r.url()));
    await page.getByRole('button', { name: /search as keyword instead/i }).click();
    const params = new URL((await req).url()).searchParams;
    expect(params.get('q')).toContain(ORCID);
    expect(params.has('orcid')).toBe(false);
    expect(page.url()).toContain('mode=keyword');

    const req2 = page.waitForRequest((r) => isApi(r.url()) && /[?&]q=/.test(r.url()));
    await page.reload();
    const params2 = new URL((await req2).url()).searchParams;
    expect(page.url()).toContain('mode=keyword');
    expect(params2.get('q')).toContain(ORCID);
    expect(params2.has('orcid')).toBe(false);
    await show(page, 'after reload');
  });

  test('T988-04 step 3: a bare ROR ID gives the same search as the ROR URL', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const req = page.waitForRequest((r) => isApi(r.url()) && r.url().includes(rorId));
    await searchBox(page).fill(rorId);
    await searchBox(page).press('Enter');
    const params = new URL((await req).url()).searchParams;
    expect(params.get('ror')).toContain(rorId);
    expect(params.has('q')).toBe(false);
    await expect(page.getByText('Treated as a ROR ID.')).toBeVisible({ timeout: 15000 });
  });

  test('T988-06 step 1: a RAiD URL opens the RAiD directly', async ({ page }) => {
    await page.goto(`${SITE}/`);
    await searchBox(page).fill(`https://raid.org/${KNOWN_RAID}`);
    await searchBox(page).press('Enter');
    await expect(page.getByText('Treated as a RAiD handle.')).toBeVisible({ timeout: 15000 });
    await expect(page.getByText(KNOWN_RAID).first(), 'the handle is shown on the RAiD card').toBeVisible({ timeout: 20000 });
    await show(page, 'RAiD opened directly');
  });

  test('T988-07 step 2: a missing RAiD returns 404 and no DOI search is made', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const urls: string[] = [];
    page.on('request', (r) => isApi(r.url()) && urls.push(r.url()));
    const res = page.waitForResponse((r) => isApi(r.url()) && r.url().includes(`/raid/${MISSING_RAID}`));
    await searchBox(page).fill(MISSING_RAID);
    await searchBox(page).press('Enter');
    const response: Response = await res;
    expect(response.status()).toBe(404);
    expect(urls.filter((u) => /[?&](doi|q)=/.test(u)), 'no DOI or keyword search').toEqual([]);
  });

  test('T988-10 step 3: result titles link to the resolver address in app-config.json', async ({ page, request }) => {
    // The demo site builds each link from raidResolverUrl in its config, not from raid.org.
    const config = await (await request.get(`${SITE}/app-config.json`)).json();
    const resolver: string = config.raidResolverUrl;
    console.log('raidResolverUrl:', resolver);
    expect(resolver, 'raidResolverUrl is set').toBeTruthy();

    await page.goto(`${SITE}/?q=coral+reef`);
    await expect(page.getByText(/^Showing|RAiDs found/).first()).toBeVisible({ timeout: 15000 });
    const links = page.locator('main h2 a');
    const count = await links.count();
    console.log('Result title links found:', count);
    expect(count, 'at least one result title is a link').toBeGreaterThan(0);
    const escaped = resolver.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    for (const href of await links.evaluateAll((els) => els.map((e) => (e as HTMLAnchorElement).href))) {
      expect.soft(href).toMatch(new RegExp(`^${escaped}/10\\.\\d+/[A-Za-z0-9._-]+$`));
    }
  });
});
