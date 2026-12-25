/**
 * Local launcher for Compose or a host JVM. Node's dotenv reader handles quoting
 * (author names can include spaces). We reject duplicates before parsing because
 * otherwise the last assignment could silently override an earlier setting.
 */
import { spawnSync } from 'node:child_process';
import { copyFileSync, mkdirSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { parseEnv } from 'node:util';

const root = fileURLToPath(new URL('../../', import.meta.url));
const publicKeys = [
  'BASE_DOMAIN', 'BRAND_NAME', 'BRAND_LOGO', 'COLOR_MODE', 'GLASS_MODE',
  'AUTHOR_NAME', 'AUTHOR_HANDLE', 'REPOSITORY_NAME',
];
const runtimeKeys = [
  'APP_ENV', 'DB_URL', 'DB_USER', 'DNS_ENABLED', 'EMAIL_ROUTING_ENABLED',
  'WEBMAIL_SEND_ENABLED', 'MCP_ENABLED',
];

/** Each file has a separate allowlist. A mistake must never put a password into public metadata. */
function readSettings(path, keys) {
  const contents = readFileSync(path, 'utf8');
  const seen = new Set();
  for (const line of contents.split(/\r?\n/)) {
    if (!line.trim() || line.trimStart().startsWith('#')) continue;
    const key = line.match(/^([A-Z][A-Z0-9_]*)=/)?.[1];
    if (!keys.includes(key) || seen.has(key)) {
      throw new Error('Unexpected or duplicate setting in ' + path);
    }
    seen.add(key);
  }
  const values = parseEnv(contents);
  for (const key of keys) {
    if (!Object.hasOwn(values, key) || (!values[key] && key !== 'BRAND_LOGO')) {
      throw new Error('Missing required setting ' + key);
    }
    if (process.env[key] !== undefined && process.env[key] !== values[key]) {
      throw new Error('Conflicting shell setting ' + key);
    }
  }
  return values;
}

/** Resolve a single local domain for Spring and Nginx, even on a rebranded checkout. */
export function localSettings(directory = root) {
  const identity = readSettings(resolve(directory, 'config/project.env'), publicKeys);
  const options = readSettings(resolve(directory, '.env.local'), runtimeKeys);
  const credentials = readSettings(resolve(directory, '.env.secrets'), ['DB_PASSWORD']);
  const labels = identity.BASE_DOMAIN.split('.');
  if (identity.BASE_DOMAIN.length > 253 || labels.length < 2 ||
      !/^[a-z]{2,63}$/.test(labels.at(-1)) ||
      labels.some(label => !/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label))) {
    throw new Error('Invalid BASE_DOMAIN');
  }
  labels[labels.length - 1] = 'test';
  if (options.APP_ENV !== 'local' ||
      runtimeKeys.some(key => key.endsWith('_ENABLED') && options[key] !== 'false')) {
    throw new Error('Local development requires local mode and disabled integrations');
  }
  if (!/^jdbc:postgresql:\/\/postgres:5432\/[a-z0-9_]+$/.test(options.DB_URL)) {
    throw new Error('Local DB_URL must reference the internal PostgreSQL service');
  }
  return { ...identity, ...options, ...credentials, BASE_DOMAIN: labels.join('.') };
}

// Only explicitly supported actions are forwarded. No shell evaluates config values.
if (import.meta.main) {
  const settings = localSettings();
  const action = process.argv[2] ?? 'up';
  const env = { ...process.env, ...settings, DB_NAME: settings.DB_URL.split('/').at(-1) };
  let command = 'docker';
  let args;
  if (action === 'backend') {
    // A native development database is dedicated to this project and listens on loopback.
    env.DB_URL = settings.DB_URL.replace('//postgres:5432/', '//127.0.0.1:55438/');
    env.BIND_ADDRESS = '127.0.0.1';
    env.BRANDING_DIR = resolve(root, 'config/branding');
    // Windows locks a running JAR. Launch a disposable copy so Maven can rebuild target/.
    mkdirSync(resolve(root, '.local'), { recursive: true });
    const runtime = resolve(root, '.local/platform.jar');
    copyFileSync(resolve(root, 'backend/target/platform-0.1.0.jar'), runtime);
    command = 'java';
    args = ['-jar', runtime];
  } else {
    const actions = new Map([
      ['up', ['up', '--build', '-d', '--wait', '--wait-timeout', '120']],
      ['check', ['config', '--quiet']],
      ['ps', ['ps']],
      ['down', ['down']],
    ]);
    if (!actions.has(action)) throw new Error('Use up, check, ps, down or backend');
    args = ['compose', '-f', 'infra/compose.yml', ...actions.get(action)];
  }
  const result = spawnSync(command, args, { cwd: root, env, stdio: 'inherit' });
  if (result.error) throw result.error;
  process.exitCode = result.status ?? 1;
}
