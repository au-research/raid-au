// RAID-1124: Brokered sign-in e2e tests using the mock identity provider.
//
// These tests click the "Mock ORCID (test only)" button on the Keycloak login
// page, sign in on the mock upstream realm, and check the user returns to the
// app signed in. They exercise the real broker, first broker login flow and
// attribute mappers without any third-party account.
//
// The mock provider is created by scripts/configure-mock-idp.sh (RAID-1123, see
// iam/doc/mock-identity-provider.md). The tests skip when the realm has no
// `mock-orcid` provider. Set E2E_REQUIRE_MOCK_IDP=true to make a missing
// provider a failure instead. The GitHub CI workflow sets it, because it runs
// the setup script first. Other pipelines that run this suite against a shared
// Keycloak without the mock (for example the CDK branch pipeline, which also
// sets CI=true) leave it unset, so the tests skip there. RAID-1131.
//
// Optional: set E2E_KEYCLOAK_ADMIN_USER and E2E_KEYCLOAK_ADMIN_PASSWORD to also
// check the account Keycloak creates (name, `orcid` attribute) and that a repeat
// sign-in reuses it. Those checks skip without admin credentials.

import { test, expect, type Browser, type Page } from "@playwright/test";

const {
  VITE_KEYCLOAK_URL,
  VITE_KEYCLOAK_REALM,
  BASE_URL,
  E2E_KEYCLOAK_ADMIN_USER,
  E2E_KEYCLOAK_ADMIN_PASSWORD,
} = process.env;

if (!VITE_KEYCLOAK_URL || !VITE_KEYCLOAK_REALM || !BASE_URL) {
  throw new Error(
    "VITE_KEYCLOAK_URL, VITE_KEYCLOAK_REALM and BASE_URL environment variables must be set."
  );
}

const keycloakUrl = VITE_KEYCLOAK_URL;
const realm = VITE_KEYCLOAK_REALM;
const keycloakOrigin = new URL(keycloakUrl).origin;
const appOrigin = new URL(BASE_URL).origin;

// Test-only credentials created by scripts/configure-mock-idp.sh. They sign in
// to the mock realm only and are not real third-party credentials.
const MOCK_ALIAS = process.env.E2E_MOCK_IDP_ALIAS ?? "mock-orcid";
const MOCK_REALM = process.env.E2E_MOCK_IDP_REALM ?? "mock-idp";
const MOCK_USER = process.env.E2E_MOCK_IDP_USER ?? "mock-orcid-user";
const MOCK_PASSWORD = process.env.E2E_MOCK_IDP_PASSWORD ?? "mock-orcid-password";
const MOCK_INITIALS = "MR"; // Mock Researcher

const hasAdmin = Boolean(E2E_KEYCLOAK_ADMIN_USER && E2E_KEYCLOAK_ADMIN_PASSWORD);

type KeycloakUser = {
  id: string;
  username: string;
  firstName?: string;
  lastName?: string;
  attributes?: Record<string, string[]>;
};

async function adminToken(page: Page): Promise<string> {
  const response = await page.request.post(
    `${keycloakUrl}/realms/master/protocol/openid-connect/token`,
    {
      form: {
        grant_type: "password",
        client_id: "admin-cli",
        username: E2E_KEYCLOAK_ADMIN_USER!,
        password: E2E_KEYCLOAK_ADMIN_PASSWORD!,
      },
    }
  );
  expect(response.ok(), "Keycloak admin token request failed").toBeTruthy();
  return (await response.json()).access_token;
}

// Users in the raid realm whose username matches the mock user. A broker-created
// user's username comes from the provider's preferred_username claim.
async function findMockUsers(page: Page): Promise<KeycloakUser[]> {
  const token = await adminToken(page);
  const response = await page.request.get(
    `${keycloakUrl}/admin/realms/${realm}/users?username=${encodeURIComponent(MOCK_USER)}&exact=true`,
    { headers: { Authorization: `Bearer ${token}` } }
  );
  expect(response.ok(), "Keycloak admin user lookup failed").toBeTruthy();
  return response.json();
}

async function deleteMockUsers(page: Page) {
  const token = await adminToken(page);
  for (const user of await findMockUsers(page)) {
    const response = await page.request.delete(
      `${keycloakUrl}/admin/realms/${realm}/users/${user.id}`,
      { headers: { Authorization: `Bearer ${token}` } }
    );
    expect(response.ok(), "Keycloak admin user delete failed").toBeTruthy();
  }
}

// Signs in through the mock provider in a fresh, unauthenticated context.
// Returns the page, signed in and back in the app.
// beforeClick runs once the mock provider is confirmed present, just before the
// button is clicked, so setup such as deleting the user never touches a Keycloak
// that has no mock provider.
async function signInWithMockProvider(
  browser: Browser,
  beforeClick?: () => Promise<void>
): Promise<Page> {
  const context = await browser.newContext({
    storageState: { cookies: [], origins: [] },
  });
  const page = await context.newPage();

  await page.goto("/");
  await page.waitForURL((url) => url.origin === keycloakOrigin, {
    timeout: 15000,
  });

  const button = page.locator(`a#social-${MOCK_ALIAS}`);
  const missing =
    `Identity provider "${MOCK_ALIAS}" is not configured in this realm. ` +
    "Run scripts/configure-mock-idp.sh.";
  // Where the setup script has just run (E2E_REQUIRE_MOCK_IDP=true), a missing
  // provider is a failure to report, not something to skip past. Elsewhere the
  // mock is simply not set up, for example a shared Keycloak that must not have it.
  if ((await button.count()) === 0) {
    if (process.env.E2E_REQUIRE_MOCK_IDP === "true") {
      throw new Error(missing);
    }
    test.skip(true, missing);
  }
  await beforeClick?.();
  await button.click();

  // Sign in on the mock upstream realm's login page.
  await page.waitForURL(new RegExp(`/realms/${MOCK_REALM}/`), {
    timeout: 15000,
  });
  await page.locator("#username").fill(MOCK_USER);
  await page.locator("#password").fill(MOCK_PASSWORD);
  await page.locator("#kc-login").click();

  // Back in the app, with the authenticated shell rendered.
  await page.waitForURL((url) => url.origin === appOrigin, { timeout: 30000 });
  await expect(page.locator('[data-testid="app-nav-bar"]')).toBeVisible({
    timeout: 30000,
  });
  return page;
}

// Both tests change the same Keycloak user, so they must not run in parallel.
test.describe.configure({ mode: "serial" });

// Set once the first sign-in has really happened, so the account check below
// only runs against an account that test created.
let firstSignInDone = false;

test.describe("Brokered sign-in through the mock identity provider", () => {
  test("first sign-in creates the account and lands signed in", async ({
    browser,
    page: adminPage,
  }) => {
    // Start from a clean slate so this really is a first login.
    const page = await signInWithMockProvider(browser, async () => {
      if (hasAdmin) {
        await deleteMockUsers(adminPage);
      }
    });

    // Not bounced back to a Keycloak page, and the mapped first and last name
    // show as initials on the account button.
    expect(new URL(page.url()).origin).toBe(appOrigin);
    await expect(page.getByText(MOCK_INITIALS, { exact: true })).toBeVisible();
    firstSignInDone = true;

    await page.context().close();
  });

  test("first sign-in maps first name, last name and orcid attribute", async ({
    page,
  }) => {
    test.skip(
      !hasAdmin,
      "Set E2E_KEYCLOAK_ADMIN_USER and E2E_KEYCLOAK_ADMIN_PASSWORD to check the created account."
    );
    test.skip(!firstSignInDone, "The first sign-in did not run, so there is no account to check.");

    const users = await findMockUsers(page);
    expect(users, "Expected the first sign-in to create one user").toHaveLength(1);

    const [user] = users;
    expect(user.firstName).toBe("Mock");
    expect(user.lastName).toBe("Researcher");
    // `sub` is mapped into the `orcid` attribute, as for the real provider.
    expect(user.attributes?.orcid?.[0] ?? "").not.toBe("");
  });

  test("repeat sign-in reuses the same account", async ({
    browser,
    page: adminPage,
  }) => {
    const before = hasAdmin ? await findMockUsers(adminPage) : [];

    const page = await signInWithMockProvider(browser);

    // No "account already exists" or profile-review screen on the way back.
    expect(new URL(page.url()).origin).toBe(appOrigin);
    await expect(page.getByText(MOCK_INITIALS, { exact: true })).toBeVisible();
    await page.context().close();

    if (hasAdmin) {
      const after = await findMockUsers(adminPage);
      expect(after, "A repeat sign-in must not create a second user").toHaveLength(1);
      expect(after[0].id).toBe(before[0].id);
    }
  });
});
