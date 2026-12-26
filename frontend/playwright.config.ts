/*
 * This configuration tells Playwright where to find the app.
 * By default the suite uses the Angular development server.
 * The gateway flag selects the already running Nginx stack.
 * A second flag chooses installed Edge for this Windows machine.
 * Each example receives a separate browser context.
 * Only one worker runs at a time to keep local resource use low.
 */
import { defineConfig } from '@playwright/test'; // Use Playwright's configuration helper.

// A local run starts Angular with its proxy. CI can instead target the
// complete Nginx deployment. The browser never needs database credentials.
const gateway = process.env['TEST_GATEWAY'] === 'true'; // Environment values are strings, so compare with the literal text true.

export default defineConfig({
  // Export a default configuration for the test runner.
  // update: The two-account lab has a separate sign-in budget window. Select it explicitly.
  testMatch:
    process.env['SHARE_LAB'] === 'true'
      ? '**/share.lab.ts'
      : process.env['CV_LAB'] === 'true'
        ? '**/cv.lab.ts'
        : process.env['SAFETY_LAB'] === 'true'
          ? '**/safety.lab.ts'
          : process.env['MCP_LAB'] === 'true'
            ? '**/mcp.lab.ts'
            : process.env['MAIL_LAB'] === 'true'
              ? '**/webmail.lab.ts'
              : process.env['HANDLE_LAB'] === 'true'
                ? '**/handles.lab.ts'
                : '**/*.spec.ts',
  testDir: './e2e', // Only discover tests in e2e.
  workers: 1, // Run examples sequentially.
  timeout: 30000, // Limit each test to 30 seconds.
  use: {
    // These defaults apply to all browser contexts.
    baseURL: gateway ? 'http://127.0.0.1:8080' : 'http://127.0.0.1:4200', // The chosen server supplies the origin for relative paths.
    channel: process.env['EDGE_BROWSER'] === 'true' ? 'msedge' : undefined, // undefined keeps Playwright's bundled Chromium.
  },
  webServer: gateway // Start a server only for the native development route.
    ? undefined // An existing gateway takes care of serving the page.
    : {
        // Angular development settings follow.
        command: 'npm run start', // Use the package start script.
        url: 'http://127.0.0.1:4200', // Wait for the local address to respond.
        reuseExistingServer: true, // Avoid starting a second instance on the same port.
        timeout: 60000, // Allow up to one minute for the initial compilation.
      },
});
