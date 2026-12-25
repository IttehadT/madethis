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
});
