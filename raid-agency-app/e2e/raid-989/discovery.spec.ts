import { test } from '@playwright/test';

const SITE = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';

// Prints what the result cards show and which outside hosts the page calls.
// It is a discovery run, not a real test: it only reports.
test('RAID-989 discovery: result cards and the lookups behind them', async ({ page }) => {
  test.setTimeout(180000);

  const hosts = new Map<string, number>();
  const lookups: string[] = [];
  page.on('request', (request) => {
    const host = new URL(request.url()).host;
    hosts.set(host, (hosts.get(host) ?? 0) + 1);
    if (!/(search|api|static)\.demo\.raid/.test(host)) {
      lookups.push(`${request.method()} ${request.url().slice(0, 150)}`);
    }
  });

  async function describePage(label: string) {
    const body = (await page.locator('body').innerText()).replace(/\n{2,}/g, '\n');
    const find = (pattern: RegExp) => [...new Set(body.match(pattern) ?? [])].join(' | ') || '-';
    const controls = await page
      .locator('button, a, [role="button"]')
      .evaluateAll((els) =>
        els
          .map((el) => (el.getAttribute('aria-label') || (el as HTMLElement).innerText || '').trim().replace(/\s+/g, ' '))
          .filter((text) => /view|show|copy|open|more|fewer|orcid|ror|isni/i.test(text))
          .slice(0, 25),
      );
    const registryLinks = await page
      .locator('a[href*="orcid.org"], a[href*="ror.org"], a[href*="isni.org"]')
      .evaluateAll((els) => els.slice(0, 6).map((el) => (el as HTMLAnchorElement).href));

    console.log(`\n=== ${label} ===`);
    console.log('Counts shown:', find(/(People|Person|Organisations?|Organization) \(\d+\)/g));
    console.log('More/fewer text:', find(/(View|Show) \d+ more[^\n]*|Show fewer[^\n]*/g));
    console.log('Name unavailable appears:', (body.match(/Name unavailable/g) ?? []).length, 'times');
    console.log('Controls:', JSON.stringify(controls));
    console.log('Registry links:', JSON.stringify(registryLinks));
    console.log('--- first part of the results text ---');
    console.log(body.slice(0, 1800));
  }

  for (const term of ['research', 'CMIP6']) {
    await page.goto(`${SITE}/`);
    await page.getByRole('textbox', { name: 'Search RAiDs' }).fill(term);
    await page.getByRole('button', { name: 'Search' }).click();
    await page.getByText(/^Showing/).first().waitFor({ timeout: 20000 });
    await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => {});
    await page.waitForTimeout(3000);
    await describePage(`Search for ${term}`);
  }

  console.log('\n=== HOSTS CALLED (count) ===');
  console.log([...hosts.entries()].map(([host, n]) => `${host}: ${n}`).join('\n'));
  console.log('\n=== OUTSIDE LOOKUPS (first 25) ===');
  console.log(lookups.slice(0, 25).join('\n') || '(none seen)');
  console.log('=== END ===');
});