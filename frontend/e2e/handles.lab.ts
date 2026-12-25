/*
 * Two independent browser contexts race for the same available spelling.
 * Each signs up through the local inbox using a unique synthetic address.
 * A home search carries a suggestion into the private dashboard.
 * The browser must still wait for a deliberate click before claiming.
 * Check the winner after reload and the other account's safe conflict message.
 * Use the native setup with a fresh rate window, separate from the identity suite.
 * All data stays on the local development installation.
 */
import { randomUUID } from 'node:crypto'; // Fresh names prevent previous runs from interfering.
import { expect, test, type Page } from '@playwright/test'; // Real browser and web assertions.
import { link } from './local-inbox'; // Local-only mailbox helper.

test('two verified visitors race for a name', async ({ page, browser, request, baseURL }) => {
  const name = 'race-' + randomUUID().slice(0, 8); // The exact same key for both visitors.
  const other = await browser.newPage({ baseURL, viewport: { width: 390, height: 844 } }); // Separate cookies and mobile layout.
  const passphrase = 'a disposable local passphrase'; // Synthetic credential for this exercise only.
  async function prepare(tab: Page): Promise<void> {
    const email = randomUUID() + '@example.test'; // Unique mailbox per account.
    await tab.goto('/'); // Start as a guest on the public application host.
    await tab.getByRole('textbox').fill(name.toUpperCase()); // Exercise lowercase normalization.
    await tab.getByRole('button', { name: 'Search' }).click();
    await tab.getByRole('link', { name: 'Continue to claim' }).click(); // Carry the proposed name through signup.
    await tab.getByRole('link', { name: 'Create an account' }).click();
    await tab.getByLabel('Email address').fill(email);
    await tab.getByRole('button', { name: 'Send verification link' }).click();
    await expect(tab.getByRole('status')).toBeVisible(); // Wait for delivery acceptance.
    await tab.goto(await link(request, email, 'verify-email')); // Visit only the controlled local origin.
    await tab.getByLabel('New password').fill(passphrase);
    await tab.getByRole('button', { name: 'Verify email' }).click();
    await tab.getByRole('link', { name: 'Sign in' }).click();
    await tab.getByLabel('Email address').fill(email);
    await tab.getByLabel('Password', { exact: true }).fill(passphrase);
    await tab.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(tab.getByLabel('Website name')).toHaveValue(name); // No auto-claim after login.
  }

  try {
    await prepare(page); // Two real registrations must complete before the race.
    await prepare(other);
    const tabs = [page, other];
    const responses = tabs.map((tab) => tab.waitForResponse('**/api/v1/handles')); // Listen before clicking.
    await Promise.all(tabs.map((tab) => tab.getByRole('button', { name: 'Claim name' }).click()));
    const codes = (await Promise.all(responses)).map((response) => response.status()); // Preserve tab order.
    expect([...codes].sort()).toEqual([201, 409]); // One winner, independent of arrival order.
    const winner = tabs[codes.indexOf(201)];
    const loser = tabs[codes.indexOf(409)];
    await expect(loser.getByRole('alert')).toContainText('unavailable'); // No owner information.
    await expect(winner.getByText('Claimed', { exact: true })).toBeVisible();
    await winner.reload(); // Re-read from PostgreSQL.
    await expect(winner.getByText(/Hosted · Unpublished/)).toBeVisible();
    await expect(winner.getByRole('link', { name: new RegExp(name) })).toBeVisible(); // Derived address.
    expect(await other.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(
      true,
    );
  } finally {
    await other.close(); // Discard the second profile even on failure.
  }
});
