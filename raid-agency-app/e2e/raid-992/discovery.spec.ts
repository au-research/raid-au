import { test, Page } from '@playwright/test';

// Read-only. Prints the colours, fonts and contrast the search site really uses.
const SITES: Array<[string, string]> = [
  ['demo', process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org'],
  ['production', process.env.SEARCH_PROD_URL ?? 'https://search.raid.org'],
];

async function inspect(page: Page, label: string) {
  const data = await page.evaluate(() => {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 1;
    const ctx = canvas.getContext('2d', { willReadFrequently: true })!;
    const toRgba = (css: string): [number, number, number, number] => {
      ctx.clearRect(0, 0, 1, 1);
      ctx.fillStyle = '#000';
      ctx.fillStyle = css;
      ctx.fillRect(0, 0, 1, 1);
      const d = ctx.getImageData(0, 0, 1, 1).data;
      return [d[0], d[1], d[2], d[3] / 255];
    };
    const hex = (c: number[]) => '#' + c.slice(0, 3).map((v) => v.toString(16).padStart(2, '0')).join('');
    const lum = (c: number[]) => {
      const f = (v: number) => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); };
      return 0.2126 * f(c[0]) + 0.7152 * f(c[1]) + 0.0722 * f(c[2]);
    };
    const ratio = (a: number[], b: number[]) => {
      const [l1, l2] = [lum(a), lum(b)].sort((x, y) => y - x);
      return (l1 + 0.05) / (l2 + 0.05);
    };
    const bgOf = (el: Element): number[] => {
      let cur: Element | null = el;
      while (cur) {
        const c = toRgba(getComputedStyle(cur).backgroundColor);
        if (c[3] > 0.99) return c;
        cur = cur.parentElement;
      }
      return [255, 255, 255, 1];
    };
    const visible = (el: Element) => {
      const r = (el as HTMLElement).getBoundingClientRect();
      const s = getComputedStyle(el);
      return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
    };
    const text = (el: Element) => (el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40);

    const out: any = { fonts: {}, primaryHits: [], ardcBlueHits: [], interactive: [], contrastFails: 0, contrastChecked: 0, worst: [] };
    const usedColours: Record<string, number> = {};
    const all = Array.from(document.querySelectorAll('body *')).filter(visible);

    for (const el of all) {
      const s = getComputedStyle(el);
      const f = s.fontFamily.split(',')[0].trim();
      out.fonts[f] = (out.fonts[f] || 0) + 1;
      for (const prop of ['color', 'backgroundColor', 'borderTopColor'] as const) {
        const c = toRgba((s as any)[prop]);
        if (c[3] > 0.5) {
          const h = hex(c);
          usedColours[h] = (usedColours[h] || 0) + 1;
          if (h === '#0073ab') out.primaryHits.push(`${el.tagName.toLowerCase()} [${prop}] "${text(el)}"`);
          if (h === '#00b0d5') out.ardcBlueHits.push(`${el.tagName.toLowerCase()} [${prop}] "${text(el)}"`);
        }
      }
      // contrast of elements that hold their own text
      const own = Array.from(el.childNodes).some((n) => n.nodeType === 3 && (n.textContent || '').trim().length > 0);
      if (own) {
        const fg = toRgba(s.color);
        const bg = bgOf(el);
        const size = parseFloat(s.fontSize);
        const bold = parseInt(s.fontWeight, 10) >= 700;
        const large = size >= 24 || (size >= 18.66 && bold);
        const need = large ? 3 : 4.5;
        const r = ratio(fg, bg);
        out.contrastChecked++;
        if (r < need) {
          out.contrastFails++;
          if (out.worst.length < 12) out.worst.push(`${r.toFixed(2)} (need ${need}) ${hex(fg)} on ${hex(bg)} ${el.tagName.toLowerCase()} "${text(el)}"`);
        }
      }
    }
    for (const el of Array.from(document.querySelectorAll('a, button, input')).filter(visible)) {
      const s = getComputedStyle(el);
      out.interactive.push(`${el.tagName.toLowerCase()} "${text(el) || (el as HTMLInputElement).placeholder || ''}" text ${hex(toRgba(s.color))} bg ${hex(toRgba(s.backgroundColor))} border ${hex(toRgba(s.borderTopColor))} font ${s.fontFamily.split(',')[0]}`);
    }
    out.colours = Object.entries(usedColours).sort((a, b) => b[1] - a[1]).slice(0, 14);
    out.logo = Array.from(document.querySelectorAll('img, svg')).filter(visible).slice(0, 4).map((e) => e.tagName + ' ' + ((e as HTMLImageElement).src || e.getAttribute('aria-label') || e.getAttribute('title') || '').slice(0, 80));
    out.headerBg = (() => { const h = document.querySelector('header, [role=banner]') as Element | null; return h ? hex(toRgba(getComputedStyle(h).backgroundColor)) : 'no header element'; })();
    return out;
  });
  console.log(`\n===== ${label} =====`);
  console.log('Fonts (first family, element count):', JSON.stringify(data.fonts));
  console.log('Most used colours:', JSON.stringify(data.colours));
  console.log('Header background:', data.headerBg);
  console.log('Logo/images:', JSON.stringify(data.logo));
  console.log(`Uses #0073ab (Blue-70): ${data.primaryHits.length} places`, JSON.stringify(data.primaryHits.slice(0, 8)));
  console.log(`Uses #00b0d5 (ARDC Blue): ${data.ardcBlueHits.length} places`, JSON.stringify(data.ardcBlueHits.slice(0, 8)));
  console.log(`Contrast: ${data.contrastFails} of ${data.contrastChecked} text elements below WCAG AA`);
  for (const w of data.worst) console.log('  LOW CONTRAST ' + w);
  console.log('Interactive elements:\n  ' + data.interactive.slice(0, 14).join('\n  '));
}

for (const [name, site] of SITES) {
  test(`RAID-992 discovery (${name}): home page and results page`, async ({ page }) => {
    test.setTimeout(90000);
    await page.goto(`${site}/`);
    await page.waitForTimeout(2500);
    await inspect(page, `${name} HOME`);
    const box = page.getByRole('textbox', { name: 'Search RAiDs' });
    await box.fill('coral reef');
    await box.press('Enter');
    await page.waitForTimeout(5000);
    await inspect(page, `${name} RESULTS`);
  });
}
