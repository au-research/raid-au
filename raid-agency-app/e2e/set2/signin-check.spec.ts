import { test, expect } from '@playwright/test';
import { APP } from './helpers';
import { signInAsTestUser } from '../shared/signin';

test('Sign in as the test user works on the branch environment', async ({ page }) => {
  await signInAsTestUser(page, APP);
  console.log('Signed-in page:', page.url());
  console.log('Footer elements on page:', await page.locator('footer').count());
  console.log('Page title:', await page.title());
  await expect(page).not.toHaveURL(/\/login/);
});
