// RAID-1122: Keycloak login page and identity provider button e2e tests.
//
// The rest of the suite seeds tokens through the direct grant and never loads
// the rendered login page. These tests load it unauthenticated and check the
// identity provider buttons (Google, AAF, ORCID) are present and start a
// redirect towards the right provider.
//
// They never contact a third-party provider: the redirect from Keycloak's
// broker endpoint is read and stubbed, not followed. Identity providers are created by hand
// in each Keycloak realm, so the tests skip when a realm has none.
//
// Optional strict check: set E2E_IDP_<ALIAS>_ORIGIN (for example
// E2E_IDP_ORCID_ORIGIN=https://sandbox.orcid.org) to assert the exact origin a
// button redirects to. Without it the test only asserts the browser leaves
// Keycloak.

import { test, expect, type Page } from "@playwright/test";

const { VITE_KEYCLOAK_URL, VITE_KEYCLOAK_REALM } = process.env;

if (!VITE_KEYCLOAK_URL || !VITE_KEYCLOAK_REALM) {
  throw new Error(
    "VITE_KEYCLOAK_URL and VITE_KEYCLOAK_REALM environment variables must be set."
  );
}

const keycloakOrigin = new URL(VITE_KEYCLOAK_URL).origin;
const realmPath = `/realms/${VITE_KEYCLOAK_REALM}/`;

// Aliases the login theme knows about (iam/themes/raid-custom/login/login.ftl),
// plus the test-only mock provider created by scripts/configure-mock-idp.sh
// (RAID-1123), which e2e realms may have.
const KNOWN_ALIASES = [
  "google",
  "aaf",
  "aaf-saml",
  "orcid",
  "mock-orcid",
] as const;

async function openLoginPage(page: Page) {
  await page.goto("/");
  await page.waitForURL((url) => url.origin === keycloakOrigin, {
    timeout: 15000,
  });
  // Theme-independent readiness signal: the login form always renders a body.
  await page.waitForLoadState("domcontentloaded");
}

async function presentAliases(page: Page): Promise<string[]> {
  // Keycloak's default theme and the RAiD themes both render each provider as
  // <a id="social-<alias>">, so this works whichever theme the realm uses.
  return page
    .locator('a[id^="social-"]')
    .evaluateAll((els) => els.map((el) => el.id.slice("social-".length)));
}

test.describe("Login page identity providers", () => {
  // Fresh, unauthenticated context for every test.
  test.use({ storageState: { cookies: [], origins: [] } });

  test("shows a button for each configured identity provider", async ({
    page,
  }) => {
    await openLoginPage(page);

    const aliases = await presentAliases(page);
    test.skip(
      aliases.length === 0,
      "This Keycloak realm has no identity providers configured."
    );

    for (const alias of aliases) {
      const button = page.locator(`a#social-${alias}`);
      await expect(button).toBeVisible();
      // Each button must carry a visible label and link to Keycloak's broker
      // endpoint for its own alias.
      await expect(button).toHaveText(/\S/);
      await expect(button).toHaveAttribute(
        "href",
        new RegExp(`/broker/${alias}/login`)
      );
    }
  });

  test("only shows identity providers the theme knows how to render", async ({
    page,
  }) => {
    await openLoginPage(page);

    const aliases = await presentAliases(page);
    test.skip(
      aliases.length === 0,
      "This Keycloak realm has no identity providers configured."
    );

    // An unknown alias still renders, but with the AAF wording and no icon.
    for (const alias of aliases) {
      expect(
        KNOWN_ALIASES as readonly string[],
        `Unexpected identity provider alias "${alias}"`
      ).toContain(alias);
    }
  });

  for (const alias of KNOWN_ALIASES) {
    test(`"${alias}" button redirects away from Keycloak`, async ({ page }) => {
      await openLoginPage(page);

      const button = page.locator(`a#social-${alias}`);
      test.skip(
        (await button.count()) === 0,
        `Identity provider "${alias}" is not configured in this realm.`
      );

      // Keycloak answers the broker URL with a redirect to the provider.
      // Chromium follows redirects inside its network stack, so a route rule
      // cannot catch the second hop. Fetch the broker URL ourselves without
      // following the redirect, read where it points, and stub the response
      // so no third-party page is ever contacted.
      let redirectLocation: string | null = null;
      await page.route(`**/broker/${alias}/login**`, async (route) => {
        const response = await route.fetch({ maxRedirects: 0 });
        redirectLocation = response.headers()["location"] ?? null;
        await route.fulfill({
          status: 200,
          contentType: "text/html",
          body: "<html><body>redirect captured</body></html>",
        });
      });

      await button.click();

      await expect
        .poll(() => redirectLocation, {
          message: `"${alias}" did not redirect to an external provider`,
          timeout: 15000,
        })
        .not.toBeNull();

      const target = new URL(redirectLocation as unknown as string);
      // The provider must be somewhere other than the app's own realm. The mock
      // provider shares Keycloak's origin (it is another realm), so compare the
      // realm path as well as the origin.
      expect(
        target.origin !== keycloakOrigin || !target.pathname.startsWith(realmPath),
        `"${alias}" redirected back into the ${VITE_KEYCLOAK_REALM} realm`
      ).toBe(true);

      const expectedOrigin =
        process.env[`E2E_IDP_${alias.toUpperCase().replace(/-/g, "_")}_ORIGIN`];
      if (expectedOrigin) {
        expect(target.origin).toBe(expectedOrigin);
      }
    });
  }
});
