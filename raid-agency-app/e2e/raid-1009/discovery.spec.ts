import { test } from '@playwright/test';

// Finds production RAiDs that have subjects, and prints each one's Subjects text.
// Read-only. Used to choose test data for T1009-02 and T1009-03.
const SEARCH = 'https://search.raid.org';
const STATIC = 'https://static.prod.raid.org.au';

test('RAID-1009 discovery: which production RAiDs have what kind of subjects', async ({ page, context }) => {
  test.setTimeout(240000);
  const handles = new Set<string>();

  for (const word of ['health', 'climate', 'ocean', 'data', 'research', 'biology', 'language', 'history']) {
    await page.goto(`${SEARCH}/`);
    const box = page.getByRole('textbox', { name: 'Search RAiDs' });
    await box.fill(word);
    await box.press('Enter');
    await page.waitForTimeout(4000);
    for (let i = 0; i < 2; i++) {
      const more = page.getByRole('button', { name: /show .*more/i }).first();
      if (await more.isVisible().catch(() => false)) { await more.click(); await page.waitForTimeout(2500); }
    }
    const body = await page.locator('body').innerText();
    const hrefs = await page.locator('a').evaluateAll((as) => as.map((a) => (a as HTMLAnchorElement).href));
    const before = handles.size;
    for (const m of (body + '\n' + hrefs.join('\n')).matchAll(/(?:raids|raid\.org)\/(10\.\d+\/[A-Za-z0-9]+)/g)) handles.add(m[1]);
    console.log(`"${word}": ${handles.size - before} new. Page says: ${body.replace(/\s+/g, ' ').slice(0, 160)}`);
    if (word === 'health') console.log('Sample links: ' + JSON.stringify(hrefs.filter((h) => !h.includes('search.raid.org')).slice(0, 6)));
  }
  console.log(`Found ${handles.size} handles`);

  const rows: string[] = [];
  const view = await context.newPage();
  for (const handle of [...handles].slice(0, 40)) {
    try {
      const r = await view.goto(`${STATIC}/raids/${handle}/`);
      if (!r || r.status() >= 400) { rows.push(`${handle} | status ${r?.status()}`); continue; }
      const body = await view.locator('body').innerText();
      const lines = body.split('\n').map((l) => l.trim()).filter(Boolean);
      const i = lines.findIndex((l) => l === 'Subjects');
      const j = lines.findIndex((l, k) => k > i && ['Dates', 'Titles', 'Descriptions', 'Contributors', 'Organisations', 'Access', 'Raw Data'].includes(l));
      const section = i < 0 ? '(no Subjects heading)' : lines.slice(i + 1, j < 0 ? i + 8 : j).join(' / ');
      rows.push(`${handle} | ${section}`);
    } catch (e) { rows.push(`${handle} | error`); }
  }
  console.log('=== SUBJECTS BY RAID ===\n' + rows.join('\n') + '\n=== END ===');
});
