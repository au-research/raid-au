import { test, expect, Page } from '@playwright/test';

// Production, read-only. The dev confirmed the fix is on https://static.prod.raid.org.au
const STATIC = process.env.STATIC_URL ?? 'https://static.prod.raid.org.au';
const DIVISION_RAID = '10.26259/609019'; // ANZSRC FoR division 42, "Health Sciences"

const HEADINGS = [
  'Dates', 'Titles', 'Descriptions', 'Contributors', 'Organisations', 'RelatedObjects',
  'Alternate Identifier', 'Alternate URLs', 'Related RAiDs', 'Access', 'Raw Data',
];

// Returns the text of one section: from its heading to the next known heading.
async function sectionText(page: Page, heading: string): Promise<string> {
  const body = await page.locator('body').innerText();
  const lines = body.split('\n').map((l) => l.trim()).filter(Boolean);
  const start = lines.findIndex((l) => l.toLowerCase() === heading.toLowerCase());
  if (start < 0) return '';
  const rest = lines.slice(start + 1);
  const end = rest.findIndex((l) => HEADINGS.some((h) => h.toLowerCase() === l.toLowerCase()));
  return (end < 0 ? rest : rest.slice(0, end)).join('\n');
}

test.describe('RAID-1009: subject label and code on the static landing page (production, read-only)', () => {
  test('T1009-01: a division-level subject shows its label and code', async ({ page }) => {
    await test.step('Open the static landing page', async () => {
      const response = await page.goto(`${STATIC}/raids/${DIVISION_RAID}/`);
      expect(response?.status(), 'the page loads').toBeLessThan(400);
      await expect(page.getByText('Subjects', { exact: true }).first()).toBeVisible();
    });

    const subjects = await sectionText(page, 'Subjects');
    console.log(`--- Subjects section ---\n${subjects}\n--- END ---`);

    await test.step('The label Health Sciences and the code 42 are shown', async () => {
      expect(subjects).toContain('Health Sciences');
      expect(subjects).toMatch(/\b42\b/);
    });

    await test.step("The text 'undefined' does not appear in Subjects", async () => {
      expect(subjects.toLowerCase()).not.toContain('undefined');
      expect(subjects.trim().length, 'the Subjects section is not empty').toBeGreaterThan(0);
    });

    await test.step('The raw data still holds the original subject id', async () => {
      await expect(page.locator('body')).toContainText('https://linked.data.gov.au/def/anzsrc-for/2020/42');
    });
  });

  // Labels and codes from the ANZSRC FoR 2020 standard (checked against the page text).
  // Format on the page: "<label> (<code>)".
  const CASES: Array<{ id: string; handle: string; subjects: Array<[string, string]> }> = [
    { id: 'T1009-03 division 32', handle: '10.26259/602520', subjects: [['Biomedical and Clinical Sciences', '32']] },
    { id: 'T1009-03 division 42', handle: '10.26259/608663', subjects: [['Health Sciences', '42']] },
    { id: 'T1009-02 4-digit Public health', handle: '10.26259/7fd9c002', subjects: [['Public health', '4206']] },
    { id: 'T1009-02 4-digit Immunology', handle: '10.26259/7f4ab9b5', subjects: [['Immunology', '3204']] },
    { id: 'T1009-02 4-digit Midwifery', handle: '10.26259/96091b01', subjects: [['Midwifery', '4204']] },
    { id: 'T1009-02 6-digit Medicine curriculum', handle: '10.26259/601531', subjects: [['Medicine, nursing and health curriculum and pedagogy', '390110']] },
    { id: 'T1009-02 6-digit Aged health care', handle: '10.26259/6f4df3d7', subjects: [['Aged health care', '420301']] },
    { id: 'T1009-03 several subjects', handle: '10.82210/8f9a99a0', subjects: [['Freshwater ecology', '310304'], ['Environmental assessment and monitoring', '410402']] },
  ];

  for (const c of CASES) {
    test(`${c.id}: ${c.handle} shows its label and code`, async ({ page }) => {
      const response = await page.goto(`${STATIC}/raids/${c.handle}/`);
      expect(response?.status(), 'the page loads').toBeLessThan(400);
      await expect(page.getByText('Subjects', { exact: true }).first()).toBeVisible();
      const subjects = await sectionText(page, 'Subjects');
      for (const [label, code] of c.subjects) {
        expect.soft(subjects, `expected "${label} (${code})"`).toContain(`${label} (${code})`);
      }
      expect.soft(subjects.toLowerCase()).not.toContain('undefined');
    });
  }

  test('T1009-03 step 3: a RAiD with no subjects renders with no undefined', async ({ page }) => {
    const response = await page.goto(`${STATIC}/raids/10.26259/634712/`);
    expect(response?.status(), 'the page loads').toBeLessThan(400);
    await expect(page.getByText('Subjects', { exact: true }).first()).toBeVisible();
    const subjects = await sectionText(page, 'Subjects');
    console.log(`--- no-subject RAiD, Subjects section ---\n${subjects}\n--- END ---`);
    expect(subjects.toLowerCase()).not.toContain('undefined');
    expect((await page.locator('body').innerText()).toLowerCase()).not.toContain('undefined');
  });
});
