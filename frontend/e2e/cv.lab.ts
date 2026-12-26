/*
 * Exercise a fresh verified identity against the native Spring and PostgreSQL app.
 * Only a disposable example.test account is used and no real mail is sent.
 * Build a draft without reserving a website and check its two responsive layouts.
 * Server persistence is tested by reloading the whole page after saving.
 * An offline field change must still appear in the local preview immediately.
 * Keep this lab separate from the other rate-limited login exercises.
 */
import { randomUUID } from 'node:crypto';
import { test, expect } from '@playwright/test';
import { link } from './local-inbox';

test('edit, preview and recover a private CV', async ({ page, request, baseURL, context }) => {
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

  await page.getByRole('link', { name: 'Open CV editor' }).click();
  const sheet = page.locator('app-cv-sheet');
  await page.getByLabel('Full name').fill('Samira Khan');
  await page.getByLabel('Headline').fill('Product designer');
  await page.getByLabel('Location').fill('Dhaka, Bangladesh');
  await page
    .getByLabel('Summary')
    .fill('I design accessible tools that help people learn at their own pace.');
  await page.getByLabel('Email', { exact: true }).fill('invalid');
  await expect(page.getByText('Enter a complete email address.')).toBeVisible();
  await page.getByLabel('Email', { exact: true }).fill('samira@example.test');
  await expect(sheet).toContainText('Samira Khan');
  await button('Save draft').click();
  await expect(page.getByRole('status')).toHaveText('Saved');
  await page.screenshot({ path: '../.local/cv-desktop.png' });
  await page.reload();
  await expect(page.getByLabel('Full name')).toHaveValue('Samira Khan');
  await context.setOffline(true);
  await page.getByLabel('Headline').fill('Interaction designer');
  await expect(sheet).toContainText('Interaction designer');
  await context.setOffline(false);
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(sheet).toBeHidden();
  await button('Preview').click();
  await expect(sheet).toBeVisible();
  await expect(sheet).toContainText('Interaction designer');
  await page.screenshot({ path: '../.local/cv-mobile.png' });
  await button('Edit').click();
  await expect(page.getByLabel('Headline')).toHaveValue('Interaction designer');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});
