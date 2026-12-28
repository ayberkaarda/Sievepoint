import { defineConfig, devices } from '@playwright/test';

const CHANGES = 'changes.spec.ts';
const WIDE = { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } };

/** The tests run against a complete stack with the sample data. */
export default defineConfig({
  testDir: 'e2e',
  // All tests share the rules and the cases of the demo.
  workers: 1,
  forbidOnly: !!process.env['CI'],
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: { baseURL: process.env['CONSOLE_URL'] ?? 'http://localhost:3000', trace: 'retain-on-failure' },
  projects: [
    {
      name: 'phone',
      testIgnore: CHANGES,
      use: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 } },
    },
    { name: 'desktop', testIgnore: CHANGES, use: WIDE },
    { name: 'changes', testMatch: CHANGES, use: WIDE },
  ],
});
