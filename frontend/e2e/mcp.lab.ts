/*
 * A local client signs in a synthetic owner through the real browser.
 * The browser handles consent and a loopback callback intercepted by Playwright.
 * Node holds the verifier and confidential client credential outside Angular.
 * The official Inspector reads a temporary private config for its HTTP requests.
 * Exercise a read, a scoped claim and a proposal requiring a separate decision.
 * Disconnect through Settings and retry with the original, now revoked token.
 * Never print a callback, token, authorization header or private config.
 */
import { execFile } from 'node:child_process';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { readFile, unlink, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { promisify } from 'node:util';
import { expect, test } from '@playwright/test';
import { link } from './local-inbox';

const root = resolve('../.local'); // Run from the Angular workspace.
const inspector = resolve(
  root,
  'mcp-inspector/node_modules/@modelcontextprotocol/inspector/clients/launcher/build/index.js',
);
const origin = 'http://127.0.0.1:4200'; // The registered native lab is deliberately loopback-only.
const resource = origin + '/mcp';
const callback = 'http://127.0.0.1:8765/callback';

/** Keep credentials out of process arguments. Only return output from successful Inspector calls. */
async function inspect(token: string, method: string, ...options: string[]): Promise<string> {
  const file = resolve(root, 'inspector-' + randomUUID() + '.key'); // Ignored even after an interrupted process.
  const lab = {
    type: 'streamable-http',
    url: resource,
    headers: { Authorization: 'Bearer ' + token },
  };
  await writeFile(file, JSON.stringify({ mcpServers: { lab } }), { flag: 'wx', mode: 0o600 });
  try {
    const args = [
      inspector,
      '--cli',
      '--stored-auth-only', // A revoked bearer must never start interactive login.
      '--config',
      file,
      '--server',
      'lab',
      '--method',
      method,
      ...options,
    ];
    const result = await promisify(execFile)(process.execPath, args, {
      env: { ...process.env, MCP_STORAGE_DIR: resolve(root, 'mcp-inspector/storage') }, // Keep test state local.
      timeout: 30000,
      windowsHide: true,
    });
    return result.stdout;
  } catch (failure) {
    // Never include the full child process error. Some clients repeat headers in diagnostic text.
    // Inspector 2.20 reports auth_required as structured output on a nonzero exit.
    if (failure instanceof Error) {
      const output =
        ('stdout' in failure ? String(failure.stdout) : '') +
        ('stderr' in failure ? String(failure.stderr) : '');
      if (/"code"\s*:\s*"auth_required"/.test(output)) return 'unauthorized';
    }
    // eslint-disable-next-line preserve-caught-error -- An attached cause could reveal the private bearer.
    throw new Error(
      'Inspector failed at ' +
        method +
        ' ' +
        (options[1] ?? '') +
        '. Check the local endpoint and CLI version.',
    );
  } finally {
    await unlink(file); // Delete only the private file this invocation created.
  }
}

test('authorize the Inspector, reserve a name, review DNS and disconnect', async ({
  page,
  request,
  baseURL,
}) => {
  test.setTimeout(180000);
  expect(baseURL).toBe(origin); // Never submit local credentials elsewhere.
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  const name = 'lab-' + randomUUID().slice(0, 8);
  const email = randomUUID() + '@example.test';
  const password = 'disposable local lab passphrase';
  await page.setViewportSize({ width: 390, height: 844 });

  // Activate a new account with the local inbox. The provider simulator never sends mail.
  await page.goto('/account/signup');
  await page.getByLabel('Email address').fill(email);
  await button('Send verification link').click();
  await expect(page.getByRole('status')).toBeVisible();
  await page.goto(await link(request, email, 'verify-email'));
  await page.getByLabel('New password').fill(password);
  await button('Verify email').click();
  await page.getByRole('link', { name: 'Sign in' }).click();
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await button('Sign in').click();
  await page.getByText('Connect an MCP client', { exact: true }).click();
  await expect(page.getByText(resource, { exact: true })).toBeVisible();

  // An intercepted navigation models the installed client's registered callback without opening a port.
  const state = randomUUID();
  const verifier = randomBytes(32).toString('base64url');
  const params = new URLSearchParams({
    response_type: 'code',
    client_id: 'local-lab',
    redirect_uri: callback,
    resource,
    state,
    code_challenge_method: 'S256',
    code_challenge: createHash('sha256').update(verifier).digest('base64url'),
    scope: 'profile:read handle:claim dns:request publish:request',
  });
  await page.route(callback + '**', (route) =>
    route.fulfill({ contentType: 'text/plain', body: 'Callback received' }),
  );
  await page.goto('/oauth2/authorize?' + params.toString());
  await expect(page.getByText(/Suggest DNS changes/)).toBeVisible();
  await expect(page.getByText(/Suggest publishing/)).toBeVisible();
  await button('Allow access').click();
  await expect(page.getByText('Callback received')).toBeVisible();
  const reply = new URL(page.url()).searchParams;
  expect(reply.get('state') === state).toBe(true); // Match the response to this specific client request.
  const code = reply.get('code');
  if (!code) throw new Error('No authorization code');

  // Exchange outside the browser. The API request context has no browser session cookie.
  const secret = await readFile(resolve(root, 'mcp-client.key'), 'utf8');
  const response = await request.post('/oauth2/token', {
    headers: { Authorization: 'Basic ' + Buffer.from('local-lab:' + secret).toString('base64') },
    form: {
      grant_type: 'authorization_code',
      code,
      redirect_uri: callback,
      resource,
      code_verifier: verifier,
    },
    maxRedirects: 0,
  });
  expect(response.status()).toBe(200);
  const result: unknown = await response.json();
  if (
    !result ||
    typeof result !== 'object' ||
    !('access_token' in result) ||
    typeof result.access_token !== 'string'
  )
    throw new Error('Token exchange failed');
  const token = result.access_token; // Scoped to this resource and temporary test account.

  // Inspector performs the real initialize handshake for each command.
  const tools = await inspect(token, 'tools/list');
  for (const tool of [
    'check_handle',
    'get_my_status',
    'get_my_cv',
    'update_my_cv',
    'list_cv_themes',
    'claim_handle',
    'request_domain_change',
    'request_publish',
    'request_unpublish',
  ])
    expect(tools).toContain(tool);
  expect(tools).not.toMatch(/webmail|admin_/);
  const call = (tool: string, ...args: string[]) =>
    inspect(token, 'tools/call', '--tool-name', tool, ...args);
  // The same read grant can discover rendering choices before a website exists.
  const themes = await call('list_cv_themes');
  for (const id of ['classic', 'modern', 'editorial', 'compact']) expect(themes).toContain(id);
  expect(await call('get_my_status')).toContain('UNCLAIMED');
  expect(await call('claim_handle', '--tool-arg', 'handle=' + name)).toContain(name);
  // An Inspector request never publishes on its own. Exercise both decisions in the editor.
  await page.setViewportSize({ width: 1400, height: 960 });
  await page.goto('/account/cv');
  await page.getByLabel('Full name').fill('Alex Example');
  await page.getByLabel('Summary').fill('Learning to build tools.');
  const sharing = page.locator('app-cv-sharing');
  const panel = sharing.locator('summary');
  await panel.click();
  await sharing.getByLabel('Full name').check();
  await sharing.getByLabel('Summary').check();
  await expect(button('Review public CV')).toBeEnabled();
  await panel.click();
  expect(await call('request_publish')).toContain('public-sharing');
  await panel.click();
  await expect(sharing).toContainText('asked to publish revision');
  await expect(sharing).toContainText('Unpublished');
  await button('Review public CV').click();
  await sharing.getByLabel('I approve this exact public preview.').check();
  await button('Publish CV').click();
  await expect(sharing).toContainText('Website published.');
  await panel.click();
  expect(await call('request_unpublish')).toContain('public-sharing');
  await panel.click();
  await expect(sharing).toContainText('asked to remove');
  await sharing.getByLabel('Remove the public copy').check();
  await button('Unpublish').click();
  await expect(sharing).toContainText('Website unpublished.');
  await page.setViewportSize({ width: 390, height: 844 });

  expect(
    await call('request_domain_change', '--tool-arg', 'destination=target.pages.dev'),
  ).toContain('pending-dns');

  // The proposing client never gets the password or the authority to approve.
  await page.goto('/account/settings#pending-dns');
  await expect(page.getByText('Point to target.pages.dev')).toBeVisible();
  await expect(button('Approve DNS change')).toHaveCount(0);
  await page.getByLabel('Current password').fill(password);
  await button('Confirm identity').click();
  await button('Approve DNS change').click();
  await expect(page.getByText(/DNS change queued/)).toBeVisible();
  await expect(page.getByText(/Permissions ·/)).toContainText('dns:request');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await button('Disconnect').click();
  await button('Confirm revocation').click();
  await expect(page.getByText('Access revoked.')).toBeVisible();
  await expect(button('Disconnect')).toHaveCount(0);
  const denied = await request.post('/mcp', {
    headers: { Authorization: 'Bearer ' + token },
    data: {},
  });
  expect(denied.status()).toBe(401); // The token's original expiration time has not yet arrived.
  expect(await inspect(token, 'tools/list')).toBe('unauthorized');
});
