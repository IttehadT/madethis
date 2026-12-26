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
  // Reorder actual form controls with the keyboard. Invalid months and links block saves.
  const open = (title: string) => page.locator('summary').filter({ hasText: title }).click();
  // A tiny synthetic WebP exercises the actual server reader without a fixture or external account.
  const photo = await page.evaluate(() => {
    const canvas = document.createElement('canvas');
    canvas.width = 120;
    canvas.height = 120;
    // A colored sample lets us check that the processed portrait survives grayscale printing.
    const pen = canvas.getContext('2d');
    if (!pen) throw new Error('Canvas unavailable');
    pen.fillStyle = 'teal';
    pen.fillRect(0, 0, 120, 120);
    pen.fillStyle = 'white';
    pen.font = 'bold 48px sans-serif';
    pen.textAlign = 'center';
    pen.fillText('SK', 60, 77);
    return canvas.toDataURL('image/webp').split(',')[1];
  });
  await open('Profile photo');
  await page.getByLabel('Choose photo').setInputFiles({
    name: 'portrait.webp',
    mimeType: 'image/webp',
    buffer: Buffer.from(photo, 'base64'),
  });
  await expect(sheet.locator('img')).toHaveJSProperty('naturalWidth', 120);
  await open('Profile photo');
  await open('Experience');
  await button('Add Experience entry').click();
  await page.getByLabel('Job title').fill('Product designer');
  await page.getByLabel('Employer').fill('North Studio');
  await page.getByLabel('Start month').fill('2025-01');
  await page.getByLabel('End month').fill('2024-01');
  await expect(button('Save draft')).toBeDisabled();
  await page.getByLabel('End month').fill('');
  await page.getByLabel('Currently here').check();
  for (const [i, text] of ['Designed accessible navigation.', 'Led user research.'].entries()) {
    await button('Add bullet').click();
    await page.getByLabel('Bullet ' + (i + 1)).fill(text);
  }
  await button('Bullet up').last().press('Enter');
  await expect(sheet.locator('li').first()).toHaveText('Led user research.');
  await open('Experience');
  await open('Projects');
  await button('Add Projects entry').click();
  await page.getByLabel('Project name').fill('Course planner');
  await page.getByLabel('Link', { exact: true }).fill('javascript:alert(1)');
  await expect(button('Save draft')).toBeDisabled();
  await expect(sheet.locator('a')).toHaveCount(0);
  await page.getByLabel('Link', { exact: true }).fill('https://example.org/');
  await button('Add Projects entry').click();
  // Wait for the next render before selecting the last field. Otherwise it may still be row one.
  await expect(page.getByLabel('Project name')).toHaveCount(2);
  await page.getByLabel('Project name').last().fill('Study guide');
  await button('Move up').last().press('Enter');
  await button('Move section up').press('Enter');
  await expect(page.locator('.controls > details > summary').nth(2)).toContainText('Projects');
  await button('Move section up').press('Enter');
  await expect(sheet.locator('h3').first()).toHaveText('Projects');
  await expect(sheet.locator('h4').first()).toHaveText('Study guide');
  await button('Remove').first().click();
  await expect(sheet.locator('h4').first()).toHaveText('Course planner');
  await open('Projects');
  // A layout choice must retain every entered character, contact, link and ordering decision.
  const content = await sheet.textContent();
  const picker = page.getByRole('group', { name: 'CV theme' });
  await page.emulateMedia({ colorScheme: 'dark' });
  for (const choice of ['modern', 'compact', 'classic', 'editorial']) {
    const option = picker.getByRole('button', { name: choice });
    await option.press('Enter');
    await expect(option).toHaveAttribute('aria-pressed', 'true');
    await expect(sheet).toHaveAttribute('data-theme', choice);
    expect(await sheet.textContent()).toBe(content);
    // Convert the browser's rendered sRGB colors to relative luminance. Check the least readable pair.
    const contrast = await sheet.evaluate((paper) => {
      function luminance(rgb: string): number {
        const [r, g, b] = Array.from(rgb.matchAll(/\d+/g), ([value]) => {
          const v = Number(value) / 255;
          return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
        });
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
      }
      const white = luminance(getComputedStyle(paper).backgroundColor);
      return Math.min(
        ...[paper, ...paper.querySelectorAll('h2,h3,a,p')].map(
          (element) => (white + 0.05) / (luminance(getComputedStyle(element).color) + 0.05),
        ),
      );
    });
    expect(contrast).toBeGreaterThanOrEqual(4.5);
    expect(await sheet.evaluate((element) => element.scrollWidth <= element.clientWidth)).toBe(
      true,
    );
  }
  await page.emulateMedia({ colorScheme: 'light' });
  await expect(page.getByRole('status')).toHaveText('Saved');
  await page.screenshot({ path: '../.local/cv-desktop.png' });
  await page.reload();
  await expect(page.getByLabel('Full name')).toHaveValue('Samira Khan');
  await expect(sheet).toHaveAttribute('data-theme', 'editorial');
  await expect(sheet).toContainText('Course planner');
  await expect(sheet.locator('img')).toHaveJSProperty('naturalWidth', 120);
  await expect(sheet).toContainText('Led user research.');
  // Hold the first response until a second edit exists. The second request must wait for the first revision.
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  const writes: number[] = [];
  await page.route('**/api/v1/me/cv', async (route) => {
    if (route.request().method() !== 'PUT') return route.continue();
    writes.push(route.request().postDataJSON().expectedRevision);
    const response = await route.fetch();
    if (writes.length === 1) await gate;
    await route.fulfill({ response });
  });
  await page.getByLabel('Headline').fill('First edit');
  await expect.poll(() => writes.length).toBe(1);
  await page.getByLabel('Headline').fill('Latest edit');
  expect(
    await page.evaluate(
      () => !window.dispatchEvent(new Event('beforeunload', { cancelable: true })),
    ),
  ).toBe(true);
  release();
  await expect.poll(() => writes.length).toBe(2);
  await expect(page.getByRole('status')).toHaveText('Saved');
  expect(writes[1]).toBe(writes[0] + 1);
  await page.unroute('**/api/v1/me/cv');
  await page.reload();
  await expect(page.getByLabel('Headline')).toHaveValue('Latest edit');
  await context.setOffline(true);
  await page.getByLabel('Headline').fill('Interaction designer');
  await expect(sheet).toContainText('Interaction designer');
  await expect(page.getByRole('alert')).toContainText('Connection interrupted');
  await context.setOffline(false);
  await button('Retry save').click();
  await expect(page.getByRole('status')).toHaveText('Saved');
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(sheet).toBeHidden();
  await button('Preview').click();
  await expect(sheet).toBeVisible();
  await expect(sheet).toContainText('Interaction designer');
  // Exercise the picker at phone width, where the form is hidden for the preview.
  for (const choice of ['compact', 'classic', 'editorial', 'modern']) {
    await picker.getByRole('button', { name: choice }).click();
    await expect(sheet).toHaveAttribute('data-theme', choice);
    expect(await sheet.evaluate((node) => node.scrollWidth <= node.clientWidth)).toBe(true);
  }
  await expect(page.getByRole('status')).toHaveText('Saved');
  await page.screenshot({ path: '../.local/cv-mobile.png' });
  await button('Edit').click();
  await expect(page.getByLabel('Headline')).toHaveValue('Interaction designer');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);

  // Competing tabs use the same live session. Preserve a local edit while the other tab wins a write.
  const other = await context.newPage();
  await other.goto('/account/cv');
  await other.getByLabel('Headline').fill('Research lead');
  await other.getByLabel('Full name').fill('Samira A. Khan');
  await other.getByRole('button', { name: 'Save draft' }).click();
  await expect(other.getByRole('status')).toHaveText('Saved');
  await page.getByLabel('Phone', { exact: true }).fill('+1 555 0111');
  await page.bringToFront();
  await page.getByLabel('Headline').fill('Senior designer');
  // Let the normal debounce initiate the rejected write, even when scrolling a narrow screen.
  await expect(page.getByRole('heading', { name: 'Review a newer draft' })).toBeVisible();
  await expect(button('Apply merge')).toBeDisabled();
  // Printing while deciding between revisions must never expose both private copies.
  await page.emulateMedia({ media: 'print' });
  await expect(page.locator('app-cv-compare')).toBeHidden();
  await page.emulateMedia({ media: 'screen' });
  await page
    .getByRole('group', { name: 'headline' })
    .getByRole('button', { name: 'This tab' })
    .click();
  await button('Apply merge').click();
  await expect(page.getByRole('status')).toHaveText('Saved');
  await page.reload();
  await expect(page.getByLabel('Full name')).toHaveValue('Samira A. Khan');
  await expect(page.getByLabel('Headline')).toHaveValue('Senior designer');
  await expect(page.getByLabel('Phone', { exact: true })).toHaveValue('+1 555 0111');
  await other.bringToFront();
  await other.getByLabel('Headline').fill('Discard me');
  await other.getByRole('button', { name: 'Discard local edits and reload' }).click();
  await expect(other.getByRole('textbox', { name: 'Headline' })).toHaveValue('Senior designer');
  await other.close();

  // Complete the sample, leaving the two panels in mobile editing mode for the first print.
  await open('Education');
  await button('Add Education entry').click();
  await page.locator('#education-0-institution').fill('Delta College');
  await page.locator('#education-0-degree').fill('Communication design');
  await open('Education');
  await open('Skills');
  await button('Add Skills entry').click();
  await page.locator('#skills-0-category').fill('Methods');
  await page.locator('#skills-0-items').fill('Prototyping, interviews and usability testing');
  await open('Skills');
  await open('Additional');
  await button('Add Additional entry').click();
  await page.locator('#additional-0-title').fill('Community mentor');
  await page
    .locator('#additional-0-details')
    .fill('Hosted an accessibility workshop for students.');
  await open('Additional');
  await expect(page.getByRole('status')).toHaveText('Saved');

  // Ctrl+P from a narrow editing view still prints the paper. The app chrome stays off every page.
  await expect(sheet).toBeHidden();
  await page.emulateMedia({ media: 'print' });
  await expect(sheet).toBeVisible();
  await expect(
    page
      .locator('.site > header, .site > footer, .controls, .top, .themes, .mobile, .caption')
      .filter({ visible: true }),
  ).toHaveCount(0);
  const output = async (name: string) => {
    await sheet.locator('img').evaluate((image: HTMLImageElement) => image.decode());
    expect(await sheet.evaluate((paper) => paper.scrollWidth <= paper.clientWidth)).toBe(true);
    const bytes = await page.pdf({
      path: '../.local/cv-' + name + '.pdf',
      preferCSSPageSize: true,
      printBackground: false,
    });
    // Chromium emits the physical page box in points. Allow one point for CSS pixel rounding.
    const pdf = bytes.toString('latin1');
    const box = pdf.match(/\/MediaBox\s*\[0 0 ([\d.]+) ([\d.]+)\]/);
    if (!box) throw new Error('PDF page dimensions missing');
    const [width, height] = name.startsWith('letter') ? [612, 792] : [595, 842];
    expect(Math.abs(Number(box[1]) - width)).toBeLessThan(1);
    expect(Math.abs(Number(box[2]) - height)).toBeLessThan(1);
    return (pdf.match(/\/Type\s*\/Page\b/g) ?? []).length;
  };
  expect(await output('a4')).toBe(1);
  await page.emulateMedia({ media: 'screen' });
  await button('Preview').click();
  await page.getByLabel('Paper size').selectOption('Letter');
  // Replace only the native dialog. Actual rendering above and below uses Chromium's PDF engine.
  await page.evaluate(() => {
    window.print = () => document.body.setAttribute('data-print-called', 'yes');
  });
  await button('Print / PDF').click();
  await expect(page.locator('body')).toHaveAttribute('data-print-called', 'yes');
  await expect(page.getByRole('status')).toHaveText('Saved');
  await page.reload();
  await page.setViewportSize({ width: 1400, height: 1000 });
  await expect(page.getByLabel('Paper size')).toHaveValue('Letter');
  await page.screenshot({ path: '../.local/cv-complete.png' });
  // One unbroken word plus several paragraphs force wrapping and genuine page breaks.
  await page.getByLabel('Summary').fill('Design notes ' + 'W'.repeat(420));
  await open('Additional');
  for (let i = 1; i <= 6; i++) {
    await button('Add Additional entry').click();
    await page.locator('#additional-' + i + '-title').fill('Workshop ' + i);
    await page
      .locator('#additional-' + i + '-details')
      .fill(('Activity ' + i + ' with students. ').repeat(24) + 'End of workshop ' + i);
  }
  await expect(page.getByRole('status')).toHaveText('Saved');
  for (const choice of ['modern', 'classic', 'compact', 'editorial']) {
    await picker.getByRole('button', { name: choice }).click();
    await expect(sheet).toHaveAttribute('data-theme', choice);
    await page.emulateMedia({ media: 'print' });
    expect(await output('letter-' + choice)).toBeGreaterThan(1);
    await page.emulateMedia({ media: 'screen' });
  }
  await expect(page.getByRole('status')).toHaveText('Saved');
});
