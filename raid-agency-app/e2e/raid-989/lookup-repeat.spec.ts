import { test, expect } from '@playwright/test';

const PROD = process.env.SEARCH_PROD_URL ?? 'https://search.raid.org';
const NESP_TITLE =
  'NESP TWQ Project 4.6 - Recommendations to maintain functioning of the Great Barrier Reef, 2018-2019 (UQ)';

type Hit = { id: string; host: string; phase: string; at: number; status?: number };

test('T989-03 step 3 diagnostic: which identifiers are looked up twice, and why', { tag: '@solo' }, async ({ page }) => {
  test.setTimeout(120000);
  let phase = 'first load';
  const started = Date.now();
  const hits: Hit[] = [];

  page.on('request', (request) => {
    const match = request
      .url()
      .match(/pub\.orcid\.org\/v3\.0\/([^/]+)\/person|api\.ror\.org\/v2\/organizations\/([^/?]+)/);
    if (match) {
      hits.push({ id: match[1] ?? match[2], host: match[1] ? 'orcid' : 'ror', phase, at: Date.now() - started });
    }
  });
  const settle = (url: string, status: number) => {
    const hit = [...hits].reverse().find((h) => url.includes(h.id) && h.status === undefined);
    if (hit) hit.status = status;
  };
  page.on('response', (response) => settle(response.url(), response.status()));
  page.on('requestfailed', (request) => settle(request.url(), -1));

  await page.goto(`${PROD}/`);
  await page.getByRole('textbox', { name: 'Search RAiDs' }).fill(`"${NESP_TITLE}"`);
  await page.getByRole('textbox', { name: 'Search RAiDs' }).press('Enter');
  await expect(page.getByText('People (31)', { exact: true })).toBeVisible({ timeout: 20000 });
  await page.waitForTimeout(3000);

  const more = page.getByRole('button', { name: 'View 29 more people' });
  const fewer = page.getByRole('button', { name: /show fewer/i }).first();

  phase = 'after View more';
  await more.click();
  await page.waitForTimeout(3000);
  phase = 'after Show fewer';
  await fewer.click();
  await page.waitForTimeout(1000);
  phase = 'after second View more';
  await more.click();
  await page.waitForTimeout(2000);
  phase = 'during scroll';
  await page.mouse.wheel(0, 4000);
  await page.waitForTimeout(1000);
  await page.mouse.wheel(0, -4000);
  await page.waitForTimeout(3000);

  const byId = new Map<string, Hit[]>();
  for (const hit of hits) byId.set(hit.id, [...(byId.get(hit.id) ?? []), hit]);
  const repeated = [...byId].filter(([, list]) => list.length > 1);
  const statuses: Record<string, number> = {};
  for (const hit of hits) statuses[String(hit.status)] = (statuses[String(hit.status)] ?? 0) + 1;

  console.log(`Lookups: ${hits.length}, distinct identifiers: ${byId.size}, statuses: ${JSON.stringify(statuses)}`);
  for (const [id, list] of repeated) {
    console.log(`REPEAT ${id}: ` + list.map((h) => `${h.host} in "${h.phase}" at ${h.at}ms, status ${h.status}`).join(' | '));
  }
  const repeatedAfterSuccess = repeated.filter(([, list]) => list.filter((h) => h.status === 200).length > 1);
  expect(repeatedAfterSuccess.length, 'identifiers looked up again after a successful lookup').toBe(0);
});