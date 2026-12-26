/*
 * Playwright opens a fresh browser context for this test.
 * No credentials or seed accounts are required for an anonymous session.
 * Check what the server really sends through Angular or Nginx.
 * The page can read the masked CSRF value but cannot read the session cookie.
 * The browser supplies Origin and sends the host-only cookie automatically.
 * First omit proof, then provide it and check the only permitted destination.
 * Assertions inspect flags and counts without printing secrets.
 */
import { expect, test } from '@playwright/test'; // Use a real browser instead of a mock HTTP client.

test('the preview stays anonymous and a session ends only with valid proof', async ({
  page,
  context,
}) => {
  await page.goto('/'); // The homepage fetches only public metadata.
  await expect(page.getByRole('textbox')).toBeVisible(); // Wait until Angular has received that metadata.
  const sessions = async () =>
    (await context.cookies()).filter((cookie) => cookie.name === 'platform-local'); // Ignore unrelated cookies.
  expect((await sessions()).length).toBe(0); // A public visit should allocate no session.

  // Fetch follows the 303 automatically. Listen to the two original POST responses
  // so the report can distinguish proof rejection (403) from throttling (429).
  const logout: { status: number; retrySeconds?: number }[] = [];
  page.on('response', (response) => {
    if (
      response.request().method() !== 'POST' ||
      new URL(response.url()).pathname !== '/api/v1/auth/logout'
    )
      return;
    const retry = response.headers()['retry-after']; // Keep only numeric timing, never cookies or a request body.
    const status = response.status();
    logout.push(
      retry && /^\d+$/.test(retry) ? { status, retrySeconds: Number(retry) } : { status },
    );
  });

  // Keep the token in the page. No cookie value or token needs to cross into the test report.
  await page.evaluate(async () => {
    const read = await fetch('/api/v1/auth/csrf'); // The first explicit GET creates a session.
    if (!read.ok) throw new Error('Session setup returned HTTP ' + read.status);
    await read.json(); // Consume the response body. The second GET will supply a fresh mask.
  });
  const cookies = await sessions();
  expect(cookies.length).toBe(1); // There should be a single local session cookie.
  expect(cookies[0].httpOnly).toBe(true); // Page JavaScript must not see the session ID.
  expect(cookies[0].sameSite).toBe('Lax'); // Permit a future top-level sign-in callback.
  expect(cookies[0].secure).toBe(false); // Only this loopback HTTP development mode uses a non-Secure cookie.
  expect(cookies[0].path).toBe('/'); // Cover the complete application.
  expect(cookies[0].domain).toBe(new URL(page.url()).hostname); // Scope to the current host.

  const result = await page.evaluate(async () => {
    const url = '/api/v1/auth/logout'; // A real POST rather than navigation to a logout link.
    const denied = await fetch(url, { method: 'POST' }); // Omit the CSRF request header on purpose.
    const read = await fetch('/api/v1/auth/csrf'); // Fetch a request token from the same session.
    if (!read.ok) throw new Error('Proof refresh returned HTTP ' + read.status);
    const { token }: { token: string } = await read.json(); // Destructure the one public field.
    const allowed = await fetch(url + '?next=https://other.test', {
      method: 'POST',
      headers: { 'X-CSRF-TOKEN': token }, // Only this write supplies proof.
    });
    return { denied: denied.status, redirected: allowed.redirected, url: allowed.url }; // No credentials.
  });
  // Check the exact statuses before the final navigation. A failed check exposes only safe diagnostics.
  expect(logout).toEqual([{ status: 403 }, { status: 303 }]);
  expect(result.denied).toBe(403); // Missing proof prevented logout.
  expect(result.redirected).toBe(true); // The protected write was accepted.
  expect(result.url).toBe(page.url()); // User input cannot redirect to another website.
  expect((await sessions()).length).toBe(0); // The browser processed the expiration header.
});
