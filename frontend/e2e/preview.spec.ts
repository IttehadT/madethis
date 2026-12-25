/*
 * These browser tests follow a visitor from initial settings to a working preview.
 * Playwright opens the actual Angular page using the configured base URL.
 * Check keyboard behavior and watch for unexpected network calls.
 * The second example intercepts one endpoint inside its own test context.
 * It demonstrates retry, rebranding and reduced transparency on a narrow screen.
 * The modified settings never leave the test browser.
 * Failures point to visible behavior rather than implementation details.
 */
import { expect, test } from '@playwright/test'; // Use real browser actions and assertions.
import type { PublicIdentity } from '../src/app/app'; // The type import disappears from the browser JavaScript.

/** Read the running installation so this suite can also verify an independently rebranded checkout. */
// Playwright supplies independent page and HTTP helpers.
test('real API, source credit and a keyboard-only address preview', async ({ page, request }) => {
  const response = await request.get('/api/v1/config'); // Ask for the selected installation's public metadata.
  expect(response.ok()).toBe(true); // Require success before reading JSON.
  const site: PublicIdentity = await response.json(); // The typed response gives expected website values.
  await page.goto('/'); // Navigate to the homepage.
  await expect(page).toHaveTitle(site.brandName + ' • Find a name'); // Wait for the title to reflect the installation.
  await expect(page.getByRole('link', { name: site.authorName })).toHaveAttribute(
    // Find the author link by its accessible name.
    'href', // Inspect its destination attribute.
    site.authorUrl, // Expect the configured profile URL.
  );
  // Look up the code link using its accessible label.
  await expect(page.getByRole('link', { name: 'Source code on GitHub' })).toHaveAttribute(
    'href', // Check its link destination too.
    site.repositoryUrl, // Use the derived repository URL.
  );
  const help = page.getByRole('button', { name: 'How it works' }); // Find the help action as a keyboard user would.
  // Verify the browser actually accepted both layers of the shared hero background.
  await expect(page.locator('.hero')).toHaveCSS(
    'background-image',
    /radial-gradient.*linear-gradient/,
  );
  await help.focus(); // Put keyboard focus on that control.
  await page.keyboard.press('Enter'); // Activate it without a mouse.
  await expect(page.getByRole('dialog')).toBeVisible(); // Wait for the native dialog to open.
  await page.keyboard.press('Escape'); // Dismiss the dialog.
  await expect(help).toBeFocused(); // Focus should return to the opener.
  const input = page.getByRole('textbox'); // Find the name input by role.
  await input.fill('x.'); // A dot makes the first input invalid.
  await input.press('Enter'); // Submit it using the keyboard.
  await expect(input).toHaveAttribute('aria-invalid', 'true'); // Expose validation errors to assistive technology.
  const calls: string[] = []; // Prepare a list of subsequent network requests.
  page.on('request', (req) => calls.push(req.url())); // Record all calls from this point onward.
  await input.fill('Mai-01'); // Use a valid mixed-case example.
  expect(calls).toEqual([]); // update: Typing stays local.
  await input.press('Enter'); // Submit one check.
  await expect(page.locator('#hint')).toContainText('mai-01.' + site.baseDomain); // The canonical result arrives.
  expect(calls.map((url) => new URL(url).pathname)).toEqual(['/api/v1/handles/availability']); // One search.
});

test('mobile rebrand and fallback to a solid appearance after a failed first request', async ({
  // Run a separate narrow-screen case.
  page, // Only the page fixture is needed here.
}) => {
  await page.setViewportSize({ width: 320, height: 720 }); // Exercise the minimum tested viewport width.
  let attempts = 0; // Track which settings attempt this is.
  // Simulate a transient failure and a second installation without changing live files.
  await page.route('**/api/v1/config', async (route) => {
    // Intercept just the browser's configuration read.
    if (++attempts === 1) {
      // Increment before comparing to one.
      await route.fulfill({ status: 503 }); // Return a temporary server failure.
      return; // Finish this attempt without fetching real data.
    }
    const response = await route.fetch(); // Let the retry reach the backend.
    await route.fulfill({
      // Replace the response in this browser only.
      json: {
        // Return a JSON object.
        ...(await response.json()), // Start with the actual settings.
        brandName: 'Example', // Change the displayed brand.
        baseDomain: 'names.test', // Select another test domain.
        colorMode: 'system', // Follow operating system colors.
        glassMode: 'solid', // Force solid surfaces.
        logoUrl: '/letter.svg', // Supply a local test image.
      },
    });
  });
  await page.emulateMedia({ colorScheme: 'dark', reducedMotion: 'reduce' }); // Simulate dark mode and reduced motion.
  await page.goto('/'); // Start the intercepted visit.
  await page.getByRole('button', { name: 'Try again' }).click(); // Request settings again.
  await expect(page.getByAltText('Example')).toBeVisible(); // Check updated logo text.
  await expect(page.locator('.site')).toHaveCSS('color-scheme', 'dark'); // Check computed dark mode.
  await expect(page.locator('.source')).toHaveCSS('backdrop-filter', 'none'); // Check blur is disabled.
  // fix: Check the rebranded input at the narrowest width. No clipping of the text field.
  const width = await page.getByRole('textbox').evaluate((field) => field.clientWidth);
  expect(width).toBeGreaterThanOrEqual(108); // Leave room for the complete hint beside the suffix.
  await page.getByRole('textbox').fill('z'.repeat(32)); // Try the longest accepted name.
  await page.getByRole('button', { name: 'Search' }).click(); // Preview by clicking this time.
  await expect(page.getByText('z'.repeat(32) + '.names.test', { exact: true })).toBeVisible(); // The full address must fit.
  // A horizontal scrollbar would make the document wider than the viewport.
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
});
