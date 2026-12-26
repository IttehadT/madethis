/*
 * Share the deployment checks with the isolated release exercise.
 * Read metadata as data. Never evaluate an operator file as shell instructions.
 * A single domain feeds both the gateway and the Spring environment.
 * Bind all HTTP probes to loopback and vary only the Host header.
 * A public DNS change is never necessary to rehearse a new name.
 * Never put secrets into a log, a process argument or the gateway configuration.
 * The launcher passes Compose only the settings accepted here.
 */
import { publicKeys, readSettings } from './local.mjs';
import { lstatSync, readFileSync, realpathSync } from 'node:fs';
import { isAbsolute, resolve, sep } from 'node:path';
import { get } from 'node:http';
import assert from 'node:assert/strict';

/** Validate the selected deployment files before Compose can interpolate anything. */
export function settings(project, secret) {
  for (const path of [project, secret]) {
    assert.ok(isAbsolute(path) && lstatSync(path).isFile(), 'Use absolute regular files');
  }
  // Permit a tracked public example. The private file must live outside this checkout.
  const root = realpathSync('.') + sep;
  assert.ok(!realpathSync(secret).startsWith(root), 'Store deployment secrets outside the repository');
  if (process.platform !== 'win32') {
    const stat = lstatSync(secret);
    assert.ok(stat.uid === process.getuid() && !(stat.mode & 0o077), 'Expected operator-only permissions');
  }
  const identity = readSettings(project, publicKeys);
  const passwords = readSettings(secret, ['BOOTSTRAP_PASSWORD', 'MIGRATION_PASSWORD', 'DB_PASSWORD']);
  // Use independently generated hexadecimal passwords, never local defaults or Compose syntax.
  const values = Object.values(passwords);
  assert.ok(values.length === 3 && new Set(values).size === 3 && values.every(v => /^[0-9a-f]{64}$/.test(v)),
    'Three distinct 32-byte passwords are required');
  for (const key of Object.keys(identity)) {
    assert.ok(publicKeys.includes(key) && !/[\x00-\x1f\x7f$]/.test(identity[key]), 'Invalid public setting');
  }
  const { BASE_DOMAIN: domain, BRAND_LOGO: logo } = identity;
  assert.ok(domain.length <= 253 && !domain.endsWith('.test') &&
    /^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/.test(domain), 'Invalid deployment domain');
  for (const value of [identity.BRAND_NAME, identity.AUTHOR_NAME]) {
    assert.ok(value.trim() && value.length <= 100, 'Invalid display text');
  }
  assert.ok(/^[A-Za-z0-9](?:[A-Za-z0-9-]{0,37}[A-Za-z0-9])?$/.test(identity.AUTHOR_HANDLE));
  assert.ok(/^[A-Za-z0-9_-][A-Za-z0-9._-]{0,99}$/.test(identity.REPOSITORY_NAME));
  assert.ok(['light', 'dark', 'system'].includes(identity.COLOR_MODE));
  assert.ok(['auto', 'solid'].includes(identity.GLASS_MODE));
  if (logo) {
    assert.ok(/^[A-Za-z0-9_-]{1,80}\.(svg|png)$/.test(logo));
    const asset = lstatSync(resolve('config/branding', logo));
    assert.ok(asset.isFile() && asset.size > 0 && asset.size <= 1048576);
  }
  return { ...identity, ...passwords };
}

/** Generate input for psql after validating the password alphabet in settings(). */
export function bootstrap(config, database, owner, runtime) {
  for (const name of [database, owner, runtime]) assert.match(name, /^[a-z][a-z0-9_]{1,62}$/);
  return [
    '\\set database ' + database, '\\set owner ' + owner, '\\set runtime ' + runtime,
    '\\set migration_password ' + config.MIGRATION_PASSWORD,
    '\\set app_password ' + config.DB_PASSWORD, readFileSync('infra/scripts/bootstrap.sql', 'utf8'),
  ].join('\n');
}

/** Only substitute the domain. Nginx evaluates its own $host and $http_host per request. */
export function render(domain) {
  return readFileSync('infra/nginx.conf.template', 'utf8').replaceAll('$' + '{BASE_DOMAIN}', domain);
}

/** Never follow redirects or open a connection to a hostname taken from a settings file. */
export function probe(port, host, path) {
  return new Promise((resolve, reject) => {
    const request = get({ hostname: '127.0.0.1', port, path, headers: { Host: host },
      signal: AbortSignal.timeout(5000) }, response => {
      let body = '';
      response.setEncoding('utf8');
      response.on('data', chunk => {
        body += chunk;
        if (body.length > 65536) response.destroy(new Error('Oversized smoke response'));
      });
      response.on('error', reject);
      response.on('end', () => resolve({ status: response.statusCode, body }));
    });
    request.on('error', reject);
  });
}

/** Check the closed installation from both sides of the wildcard boundary before handoff. */
export async function smoke(port, expected) {
  const host = expected.BASE_DOMAIN;
  const check = async (authority, path, accepted) => {
    const reply = await probe(port, authority, path);
    assert.ok(accepted.includes(reply.status), path + ' returned HTTP ' + reply.status);
    return reply.body;
  };
  await check(host, '/', [200]);
  const identity = JSON.parse(await check(host, '/api/v1/config', [200]));
  assert.equal(identity.baseDomain, host);
  assert.equal(identity.brandName, expected.BRAND_NAME);
  assert.equal(identity.repositoryUrl, 'https://github.com/' + expected.AUTHOR_HANDLE + '/' + expected.REPOSITORY_NAME);
  assert.equal(identity.colorMode, expected.COLOR_MODE);
  assert.equal(identity.glassMode, expected.GLASS_MODE);
  assert.equal(identity.authorName, expected.AUTHOR_NAME);
  assert.equal(identity.logoUrl, expected.BRAND_LOGO ? '/api/v1/brand-logo' : null);
  assert.deepEqual(JSON.parse(await check(host, '/api/v1/auth/providers', [200])), []);
  await check(host, '/api/v1/me/mail', [401, 403]);
  await check(host, '/api/v1/admin/operations', [401, 403]);
  await check(host, '/.well-known/oauth-authorization-server', [401, 403, 404]);
  await check(host, '/mcp', [401, 403, 404, 405]);
  await check('probe.' + host, '/api/v1/config', [404]);
  await check('probe.' + host, '/', [200, 404]);
  await check('two.probe.' + host, '/', [421]);
  await check('foreign.invalid.' + host, '/api/v1/config', [421]);
  await check(host, '/actuator/health', [404]);
}
