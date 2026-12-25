import { defineConfig } from '@playwright/test';

// A local run starts Angular with its proxy. CI can instead target the
// complete Nginx deployment. The browser never needs database credentials.
const gateway = process.env['TEST_GATEWAY'] === 'true';

export default defineConfig({
  testDir: './e2e',
  workers: 1,
  timeout: 30000,
  use: {
    baseURL: gateway ? 'http://127.0.0.1:8080' : 'http://127.0.0.1:4200',
    channel: process.env['EDGE_BROWSER'] === 'true' ? 'msedge' : undefined,
  },
  webServer: gateway
    ? undefined
    : {
        command: 'npm run start',
        url: 'http://127.0.0.1:4200',
        reuseExistingServer: true,
        timeout: 60000,
      },
});
