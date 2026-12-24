import { defineConfig } from '@playwright/test';

const baseURL = 'http://127.0.0.1:15174';
export default defineConfig({
  workers: 2,
  fullyParallel: true,
  testDir: './preview/tests',
  outputDir: './node_modules/.cache/prototype-results',
  use: {
    baseURL,
    actionTimeout: 10000,
    viewport: { width: 1440, height: 930 },
    launchOptions: { executablePath: process.env.PW_CHROMIUM_EXECUTABLE_PATH },
    timezoneId: 'Asia/Hong_Kong',
    trace: 'retain-on-failure'
  },
  timeout: 45_000,
  expect: { timeout: 10_000 },
  webServer: {
    command: 'node preview/serve-prototype.mjs --test',
    url: baseURL + '/preview/prototype-hub.html',
    reuseExistingServer: process.env.PW_REUSE_SERVER === '1',
    timeout: 180_000
  }
});
