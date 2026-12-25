/*
 * One disposable verified account owns a fresh website address.
 * The test uses a local capture link for account activation.
 * It exercises the same HTTP, cookies and CSRF flow as a browser user.
 * No forwarding provider, SMTP credential or external delivery is involved.
 * Allow the background worker time to verify a simulated destination.
 * A small viewport catches accidental layout overflow on a phone.
 * Run separately from other signup labs to respect the account mail budget.
 */
import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { link } from './local-inbox';

test('verify forwarding and manage a private mailbox', async ({ page, request }) => {
  test.setTimeout(80000);
  const name = 'mail-' + randomUUID().slice(0, 8);
  const passphrase = 'a disposable local passphrase';
  await page.setViewportSize({ width: 390, height: 844 });
  const email = randomUUID() + '@example.test'; // Unique mailbox per account.
  await page.goto('/'); // Start as a guest on the public application host.
  await page.getByRole('textbox').fill(name.toUpperCase()); // Exercise lowercase normalization.
  await page.getByRole('button', { name: 'Search' }).click();
  await page.getByRole('link', { name: 'Continue to claim' }).click(); // Carry the proposed name through signup.
  await page.getByRole('link', { name: 'Create an account' }).click();
  await page.getByLabel('Email address').fill(email);
  await page.getByRole('button', { name: 'Send verification link' }).click();
  await expect(page.getByRole('status')).toBeVisible(); // Wait for delivery acceptance.
  await page.goto(await link(request, email, 'verify-email')); // Visit only the controlled local origin.
  await page.getByLabel('New password').fill(passphrase);
  await page.getByRole('button', { name: 'Verify email' }).click();
  await page.getByRole('link', { name: 'Sign in' }).click();
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(passphrase);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();

  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await button('Claim name').click();
  await expect(page.getByText('Claimed', { exact: true })).toBeVisible();
  await page.getByLabel('Current password').fill(passphrase);
  await button('Confirm identity').click();
  await expect(page.getByText(/Identity confirmed for this browser/)).toBeVisible();
  await button('Open mailbox').click();
  await page.getByLabel('Forwarding address').fill(name + '@example.org');
  await button('Verify destination').click();
  await button('Simulate verification').click();
  await button('Confirm activation').click();
  await button('Receive sample').click();
  const row = page.getByRole('button', { name: /Portfolio feedback/ });
  await expect(row).toContainText('Unread');
  await row.click();
  await expect(page.getByText(/Which part did you build/)).toBeVisible();
  await button('Back to folder').click();
  await expect(row).toContainText('Read · FORWARDED');
  await row.click();
  await button('Mark unread').click();
  await expect(row).toContainText('Unread');
  await row.click();
  await button('Delete message').click();
  await button('Confirm delete').click();
  await expect(page.getByText('No messages in this folder.')).toBeVisible();
  expect(await page.evaluate(() => document.body.scrollWidth)).toBeLessThanOrEqual(390);
  await button('Disable forwarding').click();
  await button('Confirm disable').click();
  await expect(button('Verify destination')).toBeVisible({ timeout: 15000 });
});
