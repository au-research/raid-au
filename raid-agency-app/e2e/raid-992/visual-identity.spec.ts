import { test, expect, Page, Locator } from '@playwright/test';

// RAID-992: Marameo visual identity on the search site. Read-only.
// Values come from the "how to test" comment on RAID-992 (updated 11 December 2026).
// The tests skip themselves until PR #79 is deployed (the Search button is still the old blue #1f4e79).
const SITE = process.env.RAID_992_URL ?? 'https://search.demo.raid.org';
const OLD_BLUE = '#1f4e79';

const C = {
  primary: '#0073ab',
  heading: '#0b2e4f',
  body: '#434343',
  caption: '#6f6f6f',
  gold: '#f8b20e',
  highlight: '#fef0d6',
  ardcBlue: '#00b0d5',
  white: '#ffffff',
};

type Style = { color: string; bg: string; border: string; decoration: string; size: number; weight: number; radius: string; family: string; outlineStyle: string; outlineWidth: number; outlineColor: string };

// Reads computed styles from an element and converts every colour to hex (works for any CSS colour syntax).
async function styleOf(loc: Locator): Promise<Style> {
  return loc.first().evaluate((el) => {
    const ctx = Object.assign(document.createElement('canvas'), { width: 1, height: 1 }).getContext('2d', { willReadFrequently: true })!;
    const hex = (css: string) => {
      ctx.clearRect(0, 0, 1, 1); ctx.fillStyle = '#000'; ctx.fillStyle = css; ctx.fillRect(0, 0, 1, 1);
      const d = ctx.getImageData(0, 0, 1, 1).data;
      return '#' + [d[0], d[1], d[2]].map((v) => v.toString(16).padStart(2, '0')).join('');
    };
    const s = getComputedStyle(el);
    return {
      color: hex(s.color), bg: hex(s.backgroundColor), border: hex(s.borderTopColor), decoration: hex(s.textDecorationColor),
      size: parseFloat(s.fontSize), weight: parseInt(s.fontWeight, 10), radius: s.borderTopLeftRadius,
      family: s.fontFamily.split(',')[0].trim().replace(/"/g, ''),
      outlineStyle: s.outlineStyle, outlineWidth: parseFloat(s.outlineWidth), outlineColor: hex(s.outlineColor),
    };
  });
}

// Counts elements anywhere on the page that use a given colour (text, background or border).
async function countColour(page: Page, target: string): Promise<number> {
  return page.evaluate((t) => {
    const ctx = Object.assign(document.createElement('canvas'), { width: 1, height: 1 }).getContext('2d', { willReadFrequently: true })!;
    const hex = (css: string) => { ctx.clearRect(0, 0, 1, 1); ctx.fillStyle = '#000'; ctx.fillStyle = css; ctx.fillRect(0, 0, 1, 1); const d = ctx.getImageData(0, 0, 1, 1).data; return '#' + [d[0], d[1], d[2]].map((v) => v.toString(16).padStart(2, '0')).join(''); };
    let n = 0;
    for (const el of Array.from(document.querySelectorAll('body *'))) {
      const s = getComputedStyle(el);
      if ([s.color, s.backgroundColor, s.borderTopColor].some((c) => hex(c) === t)) n++;
    }
    return n;
  }, target);
}

async function contrastFailures(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const ctx = Object.assign(document.createElement('canvas'), { width: 1, height: 1 }).getContext('2d', { willReadFrequently: true })!;
    const rgba = (css: string) => { ctx.clearRect(0, 0, 1, 1); ctx.fillStyle = '#000'; ctx.fillStyle = css; ctx.fillRect(0, 0, 1, 1); const d = ctx.getImageData(0, 0, 1, 1).data; return [d[0], d[1], d[2], d[3] / 255]; };
    const hex = (c: number[]) => '#' + c.slice(0, 3).map((v) => v.toString(16).padStart(2, '0')).join('');
    const lum = (c: number[]) => { const f = (v: number) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }; return 0.2126 * f(c[0]) + 0.7152 * f(c[1]) + 0.0722 * f(c[2]); };
    const ratio = (a: number[], b: number[]) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
    const bgOf = (el: Element) => { let cur: Element | null = el; while (cur) { const c = rgba(getComputedStyle(cur).backgroundColor); if (c[3] > 0.99) return c; cur = cur.parentElement; } return [255, 255, 255, 1]; };
    const fails: string[] = [];
    for (const el of Array.from(document.querySelectorAll('body *'))) {
      const r = (el as HTMLElement).getBoundingClientRect(); const s = getComputedStyle(el);
      if (r.width === 0 || r.height === 0 || s.visibility === 'hidden' || s.display === 'none') continue;
      if (!Array.from(el.childNodes).some((n) => n.nodeType === 3 && (n.textContent || '').trim())) continue;
      const bg = bgOf(el);
      if (hex(bg) === '#a6ce39') continue; // ORCID's own green iD mark is a logo, exempt
      const size = parseFloat(s.fontSize); const bold = parseInt(s.fontWeight, 10) >= 700;
      const need = size >= 24 || (size >= 18.66 && bold) ? 3 : 4.5;
      const ratioNow = ratio(rgba(s.color), bg);
      if (ratioNow < need) fails.push(`${ratioNow.toFixed(2)} (need ${need}) ${hex(rgba(s.color))} on ${hex(bg)} "${(el.textContent || '').trim().slice(0, 40)}"`);
    }
    return fails;
  });
}

async function searchFor(page: Page, text: string) {
  await page.goto(`${SITE}/`);
  const box = page.getByRole('textbox', { name: 'Search RAiDs' });
  await box.fill(text);
  await box.press('Enter');
  await expect(page.getByText(/RAiDs? found|RAiDs shown|Treated as/).first()).toBeVisible({ timeout: 20000 });
  await page.waitForTimeout(2500);
}

const searchButton = (page: Page) => page.getByRole('button', { name: 'Search', exact: true });

test.describe('RAID-992: Marameo visual identity on the search site', () => {
  test.describe.configure({ timeout: 90000 });

  test.beforeEach(async ({ page }) => {
    await page.goto(`${SITE}/`);
    const bg = (await styleOf(searchButton(page))).bg;
    test.skip(bg === OLD_BLUE, 'PR #79 is not deployed yet: the Search button is still the old blue');
  });

  test('1 Header: white, logo left, then the search field, then a blue Search button', async ({ page }) => {
    const header = page.locator('header, [role=banner]').first();
    expect.soft((await styleOf(header)).bg, 'header background').toBe(C.white);
    const btn = await styleOf(searchButton(page));
    expect.soft(btn.bg, 'Search button background').toBe(C.primary);
    expect.soft(btn.color, 'Search button text').toBe(C.white);
    expect.soft(btn.weight, 'Search button text is bold').toBeGreaterThanOrEqual(700);
    expect.soft(btn.radius, 'Search button corners').toBe('4px');
    const field = await page.getByRole('textbox', { name: 'Search RAiDs' }).boundingBox();
    const button = await searchButton(page).boundingBox();
    const logo = await page.locator('header a, [role=banner] a, header img, header svg').first().boundingBox();
    expect.soft(logo!.x, 'logo is left of the search field').toBeLessThan(field!.x);
    expect.soft(field!.x, 'search field is left of the button').toBeLessThan(button!.x);
  });

  test('2 Colours: headings, body text, captions, links, highlight', async ({ page }) => {
    await searchFor(page, 'arms trade');
    expect.soft((await styleOf(page.getByRole('heading').first())).color, 'heading colour').toBe(C.heading);
    expect.soft((await styleOf(page.locator('p').first())).color, 'body text colour').toBe(C.body);
    const caption = page.getByText(/static\.[a-z.]*raid\.org\.au\/raids\/10\./).first();
    expect.soft((await styleOf(caption)).color, 'caption (handle) colour').toBe(C.caption);
    const more = page.getByRole('button', { name: /^View \d+ more/ }).or(page.getByText(/^View \d+ more/)).first();
    if (await more.count()) {
      const s = await styleOf(more);
      expect.soft(s.color, '"View more" colour').toBe(C.heading);
      expect.soft(s.weight, '"View more" is bold').toBeGreaterThanOrEqual(700);
      expect.soft(s.decoration, '"View more" underline colour').toBe(C.gold);
    }
    const mark = page.locator('mark').first();
    if (await mark.count()) expect.soft((await styleOf(mark)).bg, 'matched word background').toBe(C.highlight);
    expect.soft(await countColour(page, C.ardcBlue), 'places using ARDC Blue').toBe(0);
  });

  test('3 Typeface and sizes', async ({ page }) => {
    await page.goto(`${SITE}/`);
    const h1 = await styleOf(page.getByRole('heading', { name: 'Search RAiDs' }));
    expect.soft(h1.family, 'home heading typeface').toBe('Figtree');
    expect.soft(h1.size, 'home heading size').toBe(40);
    expect.soft(h1.weight, 'home heading is bold').toBeGreaterThanOrEqual(700);
    await searchFor(page, 'arms trade');
    const title = await styleOf(page.locator('a').filter({ hasText: /\w{4,}/ }).nth(1));
    console.log(`First result link: size ${title.size}, weight ${title.weight}, family ${title.family}`);
    const body = await styleOf(page.locator('p').first());
    expect.soft(body.size, 'body text size').toBe(16);
    expect.soft(body.family, 'body typeface').toBe('Figtree');
    const caption = await styleOf(page.getByText(/static\.[a-z.]*raid\.org\.au\/raids\/10\./).first());
    expect.soft(caption.size, 'caption size').toBe(14);
  });

  test('4 and 5 Home and results screenshots for comparison with Figma', async ({ page }, testInfo) => {
    await page.goto(`${SITE}/`);
    await testInfo.attach('home', { body: await page.screenshot({ fullPage: true }), contentType: 'image/png' });
    await searchFor(page, 'arms trade');
    await testInfo.attach('results-arms-trade', { body: await page.screenshot({ fullPage: true }), contentType: 'image/png' });
    expect(await page.getByText(/^View \d+ more/).count(), 'a "View more" link is present').toBeGreaterThan(0);
  });

  test('6 One RAiD shows everything: 10.82210/e68f5590 (31 people)', async ({ page }) => {
    await searchFor(page, '10.82210/e68f5590');
    await expect(page.getByText('People (31)', { exact: true }).first()).toBeVisible();
    await searchFor(page, '10.26259/488751');
    await expect(page.getByText(/static\.[a-z.]*raid\.org\.au\/raids\/10\.26259\/488751/).first()).toBeVisible();
  });

  test('8 Accessibility: contrast on the home page, a results page and a RAiD search', async ({ page }) => {
    await page.goto(`${SITE}/`);
    expect.soft(await contrastFailures(page), 'home page').toEqual([]);
    await searchFor(page, 'arms trade');
    expect.soft(await contrastFailures(page), 'results page').toEqual([]);
    await searchFor(page, '10.82210/e68f5590');
    expect.soft(await contrastFailures(page), 'RAiD search').toEqual([]);
  });

  test('8 Accessibility: the focus ring is visible, and the page reflows at 200% zoom and 390px', async ({ page }) => {
    await page.goto(`${SITE}/`);
    await page.keyboard.press('Tab');
    const focused = page.locator(':focus');
    const f = await styleOf(focused);
    const hasRing = (f.outlineStyle !== 'none' && f.outlineWidth > 0) || (await focused.evaluate((el) => getComputedStyle(el).boxShadow !== 'none'));
    expect.soft(hasRing, `the focused element has a visible focus ring (${JSON.stringify(f)})`).toBe(true);
    for (const width of [640, 390]) { // 640 CSS px is a 1280px window at 200% zoom
      await page.setViewportSize({ width, height: 800 });
      await searchFor(page, 'arms trade');
      const scrolls = await page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth + 1);
      expect.soft(scrolls, `no sideways scroll at ${width}px`).toBe(false);
    }
  });
});
