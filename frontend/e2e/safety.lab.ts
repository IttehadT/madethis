/*
 * This local browser rehearsal never uses a real account or provider.
 * Start as a guest and report a synthetic, unassigned handle.
 * Create a new account through the private verification inbox.
 * A second identity check should unlock the data download and deletion.
 * Exercise the confirmation step without logging the document contents.
 * The old browser must have no access after the final decision.
 * Run separately from other signup labs to respect request budgets.
 */
import { randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { link } from './local-inbox';

test('report, export and delete a disposable account', async ({ page, request, baseURL }) => {
  expect(baseURL).toBe('http://127.0.0.1:4200'); // This lab is local only.
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  await page.getByRole('link', { name: 'Report abuse' }).click();
  await page.getByLabel('Website name').fill('safety-' + randomUUID().slice(0, 8));
  await page.getByLabel('Reason').selectOption('SPAM');
  await button('Submit report').click();
  await expect(page.getByRole('status')).toContainText('Report received');
  const email = randomUUID() + '@example.test';
  const password = 'local disposable test password';
  await page.goto('/account/signup');
  await page.getByLabel('Email address').fill(email);
  await button('Send verification link').click();
  await expect(page.getByRole('status')).toBeVisible();
  await page.goto(await link(request, email, 'verify-email')); // Only the local capture service knows the proof.
  await page.getByLabel('New password').fill(password);
  await button('Verify email').click();
  await page.getByRole('link', { name: 'Sign in' }).click();
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await button('Sign in').click();
  await page.getByLabel('Current password').fill(password);
  await expect(button('Delete account')).toHaveCount(0);
  await button('Confirm identity').click();
  const download = page.waitForEvent('download');
  await page.getByRole('link', { name: 'Download my data' }).click();
  expect((await download).suggestedFilename()).toBe('account.json');
  await button('Delete account').click();
  await button('Keep account').click(); // The first click must never be destructive.
  await button('Delete account').click();
  await button('Permanently delete account').click();
  await expect(page.getByRole('heading', { name: 'Account access ended' })).toBeVisible();
  expect((await page.request.get('/api/v1/auth/me')).ok()).toBe(false);
});
