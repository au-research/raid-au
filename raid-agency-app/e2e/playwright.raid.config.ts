import { defineConfig, devices } from '@playwright/test';
import path from 'path';
import { fileURLToPath } from 'url';

// Config for the QA checks that live beside the developers' own e2e tests.
// It runs only the QA folders listed in testMatch, never the developers' tests.
// This repository uses ES modules, so __dirname does not exist; work it out here.
// Run from the raid-agency-app folder:
//   npx playwright test --config e2e/playwright.raid.config.ts
const here = path.dirname(fileURLToPath(import.meta.url));

export default defineConfig({
  testDir: here,
  testMatch: /(raid-(941|988|989|991|992|1009|auth)|set2)[\\/].*\.spec\.ts$/,
  fullyParallel: true,
  workers: 2,
  retries: 0,
  forbidOnly: !!process.env.CI,
  timeout: 60_000,
  expect: { timeout: 15_000 },
  outputDir: path.join(here, 'qa-results'),
  reporter: [['list'], ['html', { outputFolder: path.join(here, 'qa-report'), open: 'never' }]],
  use: {
    ...devices['Desktop Chrome'],
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
},
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'], channel: process.env.QA_BROWSER_CHANNEL || undefined },
    },
  ],
});
