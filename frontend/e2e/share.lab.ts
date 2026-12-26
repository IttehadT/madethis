/*
 * Exercise an actual browser session, form, account and PostgreSQL draft.
 * No configured domain, real user or live mail provider is contacted.
 * Claim a fresh disposable website before choosing which fields to share.
 * The exact server projection must exclude the unchecked private address.
 * Confirming an old preview cannot authorize a changed document.
 * Only synthetic content can be written in this local lab.
 */
import { randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { link } from './local-inbox';

test('review only approved saved fields before sharing a CV', async ({
  page,
  request,
  baseURL,
}) => {
  test.setTimeout(90000);
  page.setDefaultTimeout(8000);
  expect(baseURL).toBe('http://127.0.0.1:4200');
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  await page.setViewportSize({ width: 1400, height: 1000 });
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

  // Claim only a synthetic .test name on the development server.
  const name = 'sample-' + randomUUID().slice(0, 8);
  await page.getByLabel('Website name').fill(name);
  await button('Claim name').click();
  await expect(page.getByText('Claimed', { exact: true })).toBeVisible();
  const href = await page.getByRole('link', { name: new RegExp(name) }).getAttribute('href');
  const host = new URL(href!).hostname + ':8080';
  const read = (path: string, authority = host) =>
    request.get('http://127.0.0.1:8080' + path, { headers: { Host: authority }, maxRedirects: 0 });
  await page.getByRole('link', { name: 'Open CV editor' }).click();

  await page.getByLabel('Full name').fill('Kai Example');
  await page.getByLabel('Summary').fill('I build learning tools.');
  await page.getByLabel('Email', { exact: true }).fill('secret@example.test');
  const sharing = page.locator('app-cv-sharing');
  await sharing.locator('summary').click();
  const check = (name: string) => sharing.getByRole('checkbox', { name, exact: true });
  await expect(check('Full name')).not.toBeChecked();
  await check('Full name').check();
  await check('Summary').check();
  await button('Review public CV').click();
  const proof = sharing.locator('app-cv-sheet');
  await expect(proof).toContainText('Kai Example');
  await expect(proof).toContainText('learning tools');
  await expect(proof).not.toContainText('secret@example.test');
  await check('I approve this exact public preview.').check();
  await check('Phone').check();
  await expect(proof).toHaveCount(0);
  await button('Review public CV').click();
  await expect(check('I approve this exact public preview.')).not.toBeChecked();
  await expect(button('Publish CV')).toBeDisabled();
  await check('I approve this exact public preview.').check();
  await button('Publish CV').click();
  await expect(sharing).toContainText('Website published.');
  if (process.env['TEST_HOSTED'] === 'true') {
    // Check raw HTML so a client-side filter cannot conceal a server disclosure.
    const publicPage = await read('/');
    expect(publicPage.status()).toBe(200);
    expect(publicPage.headers()['x-robots-tag']).toContain('noindex');
    expect(publicPage.headers()['cache-control']).toContain('no-store');
    expect(publicPage.headers()['set-cookie']).toBeUndefined();
    const html = await publicPage.text();
    expect(html).toContain('<title>Kai Example</title>');
    expect(html).toContain('http://' + host + '/');
    expect(html).toContain('I build learning tools.');
    expect(html).not.toMatch(/secret@example|<script|\/api\/v1\/me|ng-state/);
    expect((await read('/internal/public-cv')).status()).toBe(404);
    expect((await read('/account/settings')).status()).toBe(404);
    expect((await read('/', 'nested.' + host)).status()).toBe(421);
    // A new local save must not update published HTML.
    await page.locator('app-cv-sharing summary').click();
    await page.getByLabel('Summary').fill('Confidential revision.');
    await expect(page.getByRole('status')).toHaveText('Saved');
    expect(await (await read('/')).text()).not.toContain('Confidential revision.');
    await page.locator('app-cv-sharing summary').click();
  }
  await check('Remove the public copy').check();
  await button('Unpublish').click();
  await expect(sharing).toContainText('Website unpublished.');
  if (process.env['TEST_HOSTED'] === 'true') {
    const neutral = await (await read('/')).text();
    expect(neutral).not.toContain('Kai Example');
    expect(neutral).toContain('not been published');
  }
});
