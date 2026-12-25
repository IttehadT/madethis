/*
 * Two independent browser contexts race for the same available spelling.
 * Each signs up through the local inbox using a unique synthetic address.
 * A home search carries a suggestion into the private dashboard.
 * The browser must still wait for a deliberate click before claiming.
 * update: Verify owner isolation, website withdrawal and the post-release hold.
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
    const href = await winner.getByRole('link', { name: new RegExp(name) }).getAttribute('href');
    const host = new URL(href!).hostname + ':8080'; // Canonical link supplies the configured host.
    // update: Exercise the real local wildcard through Nginx without changing the machine's DNS.
    if (process.env['TEST_HOSTED'] === 'true') {
      const gateway = 'http://127.0.0.1:8080'; // Only loopback traffic leaves the test process.
      const read = (path: string, authority = host, extra: Record<string, string> = {}) =>
        request.get(gateway + path, { headers: { Host: authority, ...extra }, maxRedirects: 0 });
      const neutral = await read('/'); // Pass the requested Host without any credentials.
      expect(neutral.status()).toBe(200);
      expect(await neutral.text()).toContain('not been published');
      expect(neutral.headers()['set-cookie']).toBeUndefined(); // No parent session leaks onto a wildcard.
      expect((await read('/api/v1/me')).status()).toBe(404); // The gateway never proxies the API.
      expect((await read('/account/settings')).status()).toBe(404); // No Angular fallback.
      expect((await read('/', 'extra.' + host)).status()).toBe(421); // A nested label is misdirected.
      expect((await read('/', 'unknown-' + host)).status()).toBe(404); // Valid but unclaimed spelling.
      expect((await read('/', host, { 'X-Forwarded-Host': 'localhost:8080' })).status()).toBe(403);
    }
    // update: Review a safe simulation, verify the exact record and return to a private page.
    if (process.env['DNS_LAB'] === 'true') {
      test.setTimeout(75000); // Allow two scheduled reads plus slow local browser startup.
      const panel = winner.locator('app-domain-settings');
      await expect(panel.getByText('Local simulation')).toBeVisible(); // Never point this lab at a real zone.
      await panel.getByRole('button', { name: 'Connect external host' }).click();
      const cname = panel.getByLabel('Destination hostname');
      await cname.fill('localhost'); // The policy must run before confirmation.
      await panel.getByRole('button', { name: 'Review DNS change' }).click();
      await expect(panel.getByRole('alert')).toContainText('public hostname');
      await cname.fill('Pages.GitHub.IO.');
      await panel.getByRole('button', { name: 'Review DNS change' }).click();
      await expect(panel.getByText(/Enable HTTPS/i)).toBeVisible();
      await expect(panel.locator('.entry')).toContainText(new URL(href!).hostname);
      await expect(panel.locator('.entry')).toContainText('pages.github.io');
      await panel.getByRole('button', { name: 'Confirm DNS change' }).click();
      await expect(panel.getByText(/Provider accepted/)).toBeVisible({ timeout: 10000 });
      await expect(panel.getByText(/External records verified/)).toBeVisible({ timeout: 20000 });
      await winner.reload(); // A fresh component must see the persisted provider observations.
      await expect(panel.getByText('Last verified records')).toBeVisible();
      await panel.getByRole('button', { name: 'Return to hosted' }).click();
      await expect(panel.getByText(/Remove managed DNS records/)).toBeVisible();
      await panel.getByRole('button', { name: 'Confirm DNS change' }).click();
      await expect(panel.getByText(/Hosted · Unpublished/)).toBeVisible({ timeout: 10000 });
    }
    // A regular sign-in gives ownership but does not unlock the release button.
    await expect(winner.getByRole('button', { name: 'Release name' })).toHaveCount(0);
    await winner.getByLabel('Current password').fill(passphrase);
    await winner.getByRole('button', { name: 'Confirm identity' }).click(); // Check a credential on the same grant.
    await winner.getByRole('button', { name: 'Release name' }).click();
    await winner.getByLabel('Type ' + name + ' to confirm').fill('wrong-name'); // A typo must preserve the website.
    await winner.getByRole('button', { name: 'Confirm release' }).click();
    await expect(winner.getByRole('alert')).toContainText('exact website name');
    await winner.getByRole('button', { name: 'Cancel' }).click(); // Back out of the destructive action.
    await winner.getByRole('button', { name: 'Release name' }).click();
    await winner.getByLabel('Type ' + name + ' to confirm').fill(name);
    await winner.getByRole('button', { name: 'Confirm release' }).click(); // Explicit, final consent.
    await expect(winner.getByText(/Name released/)).toBeVisible();
    await winner.reload(); // An account deadline survives a full reload.
    await expect(winner.getByText(/Name released/)).toBeVisible();
    await expect(winner.getByRole('button', { name: 'Claim name' })).toHaveCount(0);
    if (process.env['TEST_HOSTED'] === 'true') {
      const withdrawn = await request.get('http://127.0.0.1:8080/', { headers: { Host: host } });
      expect(withdrawn.status()).toBe(404); // Same host immediately loses its public document.
    }
    await loser.goto('/'); // A fresh public search must still respect the name hold.
    await loser.getByRole('textbox').fill(name);
    await loser.getByRole('button', { name: 'Search' }).click();
    await expect(loser.locator('#hint')).toContainText('is unavailable');
    expect(await other.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(
      true,
    );
  } finally {
    await other.close(); // Discard the second profile even on failure.
  }
});
