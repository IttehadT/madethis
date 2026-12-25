import { expect, test } from '@playwright/test';
import type { PublicIdentity } from '../src/app/app';

/** Read the running installation so this suite can also verify an independently rebranded checkout. */
test('real API, source credit and a keyboard-only address preview', async ({ page, request }) => {
  const response = await request.get('/api/v1/config');
  expect(response.ok()).toBe(true);
  const site: PublicIdentity = await response.json();
  await page.goto('/');
  await expect(page).toHaveTitle(site.brandName + ' • Address preview');
  await expect(page.getByRole('link', { name: site.authorName })).toHaveAttribute(
    'href',
    site.authorUrl,
  );
  await expect(page.getByRole('link', { name: 'Source code on GitHub' })).toHaveAttribute(
    'href',
    site.repositoryUrl,
  );
  const help = page.getByRole('button', { name: 'How it works' });
  await help.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(help).toBeFocused();
  const input = page.getByRole('textbox');
  await input.fill('x.');
  await input.press('Enter');
  await expect(input).toHaveAttribute('aria-invalid', 'true');
  const calls: string[] = [];
  page.on('request', (req) => calls.push(req.url()));
  await input.fill('Mai-01');
  await input.press('Enter');
  await expect(page.getByText('mai-01.' + site.baseDomain)).toBeVisible();
  await expect(page.getByText('mai-01@' + site.baseDomain)).toBeVisible();
  expect(calls).toEqual([]);
});

test('mobile rebrand and fallback to a solid appearance after a failed first request', async ({
  page,
}) => {
  await page.setViewportSize({ width: 320, height: 720 });
  let attempts = 0;
  // Simulate a transient failure and a second installation without changing live files.
  await page.route('**/api/v1/config', async (route) => {
    if (++attempts === 1) {
      await route.fulfill({ status: 503 });
      return;
    }
    const response = await route.fetch();
    await route.fulfill({
      json: {
        ...(await response.json()),
        brandName: 'Example',
        baseDomain: 'names.test',
        colorMode: 'system',
        glassMode: 'solid',
        logoUrl: '/letter.svg',
      },
    });
  });
  await page.emulateMedia({ colorScheme: 'dark', reducedMotion: 'reduce' });
  await page.goto('/');
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(page.getByAltText('Example')).toBeVisible();
  await expect(page.locator('.site')).toHaveCSS('color-scheme', 'dark');
  await expect(page.locator('.source')).toHaveCSS('backdrop-filter', 'none');
  await page.getByRole('textbox').fill('z'.repeat(32));
  await page.getByRole('button', { name: 'Preview' }).click();
  await expect(page.getByText('z'.repeat(32) + '@names.test')).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
});
