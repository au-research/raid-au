import { test, expect } from '@playwright/test';
import * as tls from 'node:tls';

// RAID-991 open steps that need no sign-in. Run against the demo search site.
const SITE = process.env.SEARCH_DEMO_URL ?? 'https://search.demo.raid.org';
const HOST = new URL(SITE).hostname;

test.describe('RAID-991 open steps (demo)', () => {
  test('T991-01 step 2: the certificate is valid and covers the site name', async () => {
    const cert = await new Promise<tls.PeerCertificate>((resolve, reject) => {
      const socket = tls.connect({ host: HOST, port: 443, servername: HOST }, () => {
        const c = socket.getPeerCertificate();
        const authorised = socket.authorized;
        socket.end();
        if (!authorised) reject(new Error(`certificate not trusted: ${socket.authorizationError}`));
        else resolve(c);
      });
      socket.on('error', reject);
    });
    console.log('Certificate subject:', cert.subject?.CN, '| valid from', cert.valid_from, 'to', cert.valid_to);
    console.log('Subject alternative names:', cert.subjectaltname);
    const now = Date.now();
    expect(new Date(cert.valid_from).getTime()).toBeLessThan(now);
    expect(new Date(cert.valid_to).getTime()).toBeGreaterThan(now);
    const names = (cert.subjectaltname ?? '').split(',').map((s) => s.trim().replace(/^DNS:/, ''));
    const covers = names.some((n) => n === HOST || (n.startsWith('*.') && HOST.endsWith(n.slice(1))));
    expect(covers, `names were ${names.join(', ')}`).toBe(true);
  });

  test('T991-02 step 2: app-config.json has the expected fields and no secrets', async ({ request }) => {
    const response = await request.get(`${SITE}/app-config.json`);
    expect(response.ok()).toBeTruthy();
    const text = await response.text();
    const config = JSON.parse(text);
    console.log('Top-level keys:', Object.keys(config));
    console.log(text.slice(0, 1500));

    expect(text, 'API host').toContain('api.demo.raid.org');
    expect(text, 'raid.org host').toContain('raid.org');
    expect.soft(/nameLookup/i.test(text), 'a nameLookup setting is present').toBe(true);
    expect.soft(text.match(/10\.\d{4,5}/g)?.length ?? 0, 'prefixes are listed (expect 16)').toBeGreaterThan(0);
    expect(text).not.toMatch(/secret|password|token|api[_-]?key/i);
  });

  test('T991-02 step 3: app-config.json is requested when the page loads', async ({ page }) => {
    const configRequest = page.waitForRequest((r) => r.url().endsWith('/app-config.json'));
    await page.goto(`${SITE}/`);
    const request = await configRequest;
    expect(request.method()).toBe('GET');
  });

  test('T991-04 step 4: there is no Content-Security-Policy header yet (known gap)', async ({ request }) => {
    const response = await request.get(`${SITE}/`);
    const csp = response.headers()['content-security-policy'];
    test.info().annotations.push({
      type: 'known gap',
      description: 'No Content-Security-Policy header yet. This fails on the day one is added, so update the ticket.',
    });
    expect(csp, 'a Content-Security-Policy header was found. Record its value on the ticket.').toBeUndefined();
  });
});
