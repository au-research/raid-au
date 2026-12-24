import { test, expect } from '@playwright/test';
import { APP, KEYCLOAK, REALM } from '../helpers';

// RAID-1073: public Keycloak endpoint that returns the realm's login theme. No sign-in needed.
const URL = `${KEYCLOAK}/realms/${REALM}/theme`;

test.describe('RAID-1073: realm login theme endpoint (test)', () => {
  test('T1073-01: returns the login theme, and only that', async ({ request }) => {
    const response = await request.get(URL);
    expect(response.status()).toBe(200);
    const body = await response.json();
    console.log('Theme endpoint body:', JSON.stringify(body));
    expect(body).toHaveProperty('loginTheme');
    expect(Object.keys(body)).toEqual(['loginTheme']);
  });

  test('T1073-02: allows the web app origin (CORS)', async ({ request }) => {
    const preflight = await request.fetch(URL, {
      method: 'OPTIONS',
      headers: { Origin: APP, 'Access-Control-Request-Method': 'GET' },
    });
    const allowMethods = preflight.headers()['access-control-allow-methods'] ?? '';
    console.log('Preflight status', preflight.status(), '| allow-methods:', allowMethods);
    expect(preflight.status()).toBeLessThan(300);
    expect(allowMethods.toUpperCase()).toContain('GET');

    const get = await request.get(URL, { headers: { Origin: APP } });
    const allowed = get.headers()['access-control-allow-origin'] ?? '';
    console.log('GET allow-origin:', allowed);
    expect(allowed === '*' || allowed === APP, `allow-origin was "${allowed}"`).toBe(true);
  });

  test('T1073-03: an unknown realm returns 404', async ({ request }) => {
    const response = await request.get(`${KEYCLOAK}/realms/does-not-exist/theme`);
    expect(response.status()).toBe(404);
  });
});
