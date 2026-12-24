import { test, expect } from '@playwright/test';
import { signInAndSave, RAID_APP } from './auth';

test('the RAiD test user can sign in and see the app', async ({ page }) => {
  await signInAndSave(page);
  await page.goto(RAID_APP);
  await expect(page.locator('[data-testid="app-nav-bar"]')).toBeVisible();
  console.log('Signed in. Page title:', await page.title());
});
