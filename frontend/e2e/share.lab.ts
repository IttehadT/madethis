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
  await check('Remove the public copy').check();
  await button('Unpublish').click();
  await expect(sharing).toContainText('Website unpublished.');
});
