/*
 * The native browser test creates only randomized .test email addresses.
 * Playwright's request client can read the local preview outside the browser.
 * It finds the matching proof without printing the private inbox.
 * Opening the link twice demonstrates that rendering never consumes a proof.
 * Only a deliberate password submission activates the pending user.
 * A separate backend suite checks token replay, expiry and stored encoding.
 */
import { expect, test, type APIRequestContext } from '@playwright/test'; // Browser actions and isolated HTTP client.
import { randomUUID } from 'node:crypto'; // Unique local fixture for each run.

test.skip(process.env['TEST_GATEWAY'] === 'true', 'Native loopback preview only'); // No gateway access to mail.

async function link(request: APIRequestContext, address: string, action: string): Promise<string> {
  let fragment = ''; // Keep secrets out of expected output and assertion text.
  await expect
    .poll(async () => {
      const response = await request.get('http://127.0.0.1:8081/dev/mail', {
        headers: { 'X-Local-Inbox': 'preview' },
      });
      const mail = (await response.text())
        .split('\n\n---\n\n')
        .reverse()
        .find((m) => m.startsWith('To: ' + address + '\n') && m.includes('#' + action + '='));
      fragment = mail?.split('#')[1]?.split('\n')[0] ?? ''; // Use only the fragment on our controlled local origin.
      return fragment.length > 0;
    })
    .toBe(true);
  return '/#' + fragment;
}

test('email confirmation requires a deliberate submission', async ({ page, request }) => {
  const email = randomUUID() + '@example.test'; // A unique synthetic signup.
  await page.goto('/account/signup');
  await page.getByLabel('Email address').fill(email);
  await page.getByRole('button', { name: 'Send verification link' }).click();
  await expect(page.getByRole('status')).toBeVisible();
  const verify = await link(request, email, 'verify-email');
  await page.goto(verify); // Simulate a link preview.
  await expect(page.getByLabel('New password')).toBeVisible();
  expect(new URL(page.url()).hash).toBe(''); // History no longer exposes the proof.
  await page.goto(verify); // Now the mailbox owner opens it.
  await page.getByLabel('New password').fill('temporary test passphrase');
  await page.getByRole('button', { name: 'Verify email' }).click();
  await expect(page.getByRole('heading', { name: 'Account created' })).toBeVisible();
  // Sign in after verification, then recover from an independent browser context.
  await page.getByRole('link', { name: 'Sign in' }).click();
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill('temporary test passphrase');
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByText(email, { exact: true })).toBeVisible();
  const recovery = await page.context().browser()!.newPage({ baseURL: 'http://127.0.0.1:4200' });
  try {
    await recovery.goto('/account/forgot');
    await recovery.getByLabel('Email address').fill(email);
    await recovery.getByRole('button', { name: 'Send reset link' }).click();
    await expect(recovery.getByRole('status')).toBeVisible();
    await recovery.goto(await link(request, email, 'reset-password'));
    await recovery.getByLabel('New password').fill('replacement test passphrase');
    await recovery.getByRole('button', { name: 'Change password' }).click();
    await expect(recovery.getByRole('heading', { name: 'Password changed' })).toBeVisible();
    await page.reload(); // The first cookie still exists but its permission has been revoked.
    await expect(page.getByRole('alert')).toBeVisible();
    await recovery.getByRole('link', { name: 'Sign in' }).click();
    await recovery.getByLabel('Email address').fill(email);
    await recovery.getByLabel('Password', { exact: true }).fill('replacement test passphrase');
    await recovery.getByRole('button', { name: 'Sign in', exact: true }).click();
    // Recheck this browser, then prove the replacement mailbox from a narrow screen.
    await recovery.setViewportSize({ width: 390, height: 844 });
    await recovery.getByLabel('Current password').fill('replacement test passphrase');
    await recovery.getByRole('button', { name: 'Confirm identity' }).click();
    const changed = randomUUID() + '@example.test';
    await recovery.getByLabel('New email address').fill(changed);
    await recovery.getByRole('button', { name: 'Verify new email' }).click();
    await expect(recovery.getByRole('status')).toContainText('confirmation link');
    await recovery.goto(await link(request, changed, 'change-email'));
    await recovery.getByRole('button', { name: 'Confirm new email' }).click();
    await expect(recovery.getByText(changed, { exact: true })).toBeVisible();
    expect(await recovery.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(
      true,
    );
    await recovery.getByRole('button', { name: 'Sign out' }).click();
    await expect(recovery).toHaveURL('http://127.0.0.1:4200/');
  } finally {
    await recovery.close(); // Discard the second browser and its cookies.
  }
});

// Simulated approvals still exercise real session rotation and persistent identity lookup.
for (const provider of ['GitHub', 'Google']) {
  test(provider + ' cancellation and local sign-in', async ({ page }) => {
    await page.goto('/account/login');
    await page.getByRole('button', { name: 'Continue with ' + provider }).click();
    await page.getByRole('button', { name: 'Cancel' }).click();
    await page.getByRole('button', { name: 'Continue with ' + provider }).click();
    await page.getByRole('button', { name: 'Continue with test account' }).click();
    await expect(
      page.getByText(provider.toLowerCase() + '@example.test', { exact: true }),
    ).toBeVisible();
    await page.getByRole('button', { name: 'Sign out' }).click();
    await expect(page).toHaveURL('http://127.0.0.1:4200/');
  });
}
