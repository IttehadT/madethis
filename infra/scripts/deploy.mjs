/*
 * The shell entry point owns the host lock, disk and verified backup checks.
 * This companion runs only a closed, maintenance-window installation.
 * Validate metadata, DNS, proxy syntax and the existing database before changing services.
 * Run Flyway without a listening server, then switch to a restricted application login.
 * Wait for readiness and repeat the same smoke tests used in the native exercise.
 * Leave ingress closed even on success. The later release gate belongs to the owner.
 * Record revision, schema and backup references without credentials or user content.
 */
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { Resolver } from 'node:dns/promises';
import { readFileSync, renameSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { bootstrap, render, settings, smoke } from './release.mjs';

const { RELEASE_STATE, RELEASE_ID, PROJECT_CONFIG_FILE, SECRETS_FILE, INSTALL_MODE, BACKUP_SHA256,
  RESTORED_REVISION, RESTORED_SCHEMA, PATH, HOME, DOCKER_HOST } = process.env;
const mode = process.argv[2];
assert.ok(process.env.RELEASE_HOST_CHECKED === RELEASE_ID && /^[a-f0-9]{40}$/.test(RELEASE_ID) &&
  ['first', 'upgrade'].includes(INSTALL_MODE) && ['--check', '--apply', '--rollback'].includes(mode), 'Start with deploy.sh');
const config = settings(PROJECT_CONFIG_FILE, SECRETS_FILE);
const first = INSTALL_MODE === 'first';
const rollback = mode === '--rollback';
// Fingerprint only public settings and the reviewed asset. Private values never enter history.
const metadata = createHash('sha256').update(readFileSync(PROJECT_CONFIG_FILE));
if (config.BRAND_LOGO) metadata.update(readFileSync(join('config/branding', config.BRAND_LOGO)));
const branding = metadata.digest('hex');
const record = join(RELEASE_STATE, 'current.json');
const previous = first ? null : JSON.parse(readFileSync(record, 'utf8'));
const env = { PATH, HOME, DOCKER_HOST, ...config, RELEASE_ID };
const file = 'infra/release.yml';

// Docker errors can include interpolated settings. Report the step only, never stdout, stderr or stdin.
function docker(args, input = '', timeout = 120000) {
  const result = spawnSync('docker', args, { env, timeout, encoding: 'utf8', input, maxBuffer: 8 * 1024 * 1024 });
  if (result.status !== 0) throw new Error('Closed release failed at docker ' + (args[0] === 'compose' ? args[7] : args[0]));
  return result.stdout.trim();
}
const compose = (args, input, timeout) => docker(['compose', '--env-file', '/dev/null', '-f', file,
  '--profile', 'migration', ...args], input, timeout);
const sql = (input, role = 'platform_owner') => compose(['exec', '-T', 'postgres', 'psql', '-XqAt',
  '-v', 'ON_ERROR_STOP=1', '-U', role, '-d', 'platform'], input);
const version = () => sql('SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;');
const resolver = new Resolver({ timeout: 3000, tries: 2 });
for (const name of [config.BASE_DOMAIN, 'probe-' + RELEASE_ID.slice(0, 10) + '.' + config.BASE_DOMAIN]) {
  assert.ok((await resolver.resolve4(name)).length, 'Missing apex or wildcard DNS');
}
compose(['config', '--quiet']);
// Validate in a temporary, disconnected container. The planned upstream alias needs no live backend.
const nginx = readFileSync('infra/frontend.Dockerfile', 'utf8').match(/^FROM (nginx:\S+@sha256:[0-9a-f]{64})$/m);
assert.ok(nginx, 'Missing gateway pin');
docker(['run', '--rm', '-i', '--pull=never', '--network=none', '--add-host=backend:127.0.0.1', '--add-host=renderer:127.0.0.1',
  '--platform=linux/arm64', '--entrypoint=sh', nginx[1], '-ec',
  'cat > /etc/nginx/conf.d/default.conf && nginx -t'], render(config.BASE_DOMAIN));

if (!first) {
  // Refuse a missing volume, different installation or stale recovery reference before restarting anything.
  assert.ok(previous.revision === RESTORED_REVISION && previous.schema === RESTORED_SCHEMA &&
    /^[a-f0-9]{64}$/.test(BACKUP_SHA256), 'Backup revision or schema does not match');
  if (rollback) {
    // Only the recorded checkout and configuration may restart after a failed candidate.
    assert.ok(previous.revision === RELEASE_ID && previous.branding === branding, 'Use the last verified checkout and metadata');
  }
  const id = compose(['ps', '-q', 'postgres']);
  assert.match(id, /^[a-f0-9]{12,64}$/);
  const mounts = JSON.parse(docker(['inspect', '--format', '{{json .Mounts}}', id]));
  assert.ok(mounts.some(m => m.Name === 'madethis-release-data' && m.Destination === '/var/lib/postgresql'));
  assert.equal(version(), previous.schema, 'Unknown schema. Keep maintenance active and investigate.');
  assert.equal(sql('SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname=current_database();'), 'platform_owner');
  if (previous.domain !== config.BASE_DOMAIN) {
    // Revoking grants is separately authorized. An issuer switch must never inherit old sessions.
    assert.equal(sql('SELECT NOT EXISTS (SELECT 1 FROM platform.access_grants) AND NOT EXISTS ' +
      '(SELECT 1 FROM public.oauth2_authorization);'), 't', 'Revoke prior sessions and authorizations first');
  }
}
console.log('Closed staging preflight passed. No external routing changes.');
if (mode === '--apply' || rollback) {
  // Build before interrupting a healthy service. The Dockerfiles use digest-pinned ARM64-compatible bases.
  // A configuration-only switch reuses the reviewed images, preserving rollback even at the same revision.
  const reuseImages = previous?.revision === RELEASE_ID;
  if (!reuseImages) compose(['build', '--quiet', 'backend', 'renderer', 'gateway'], '', 1800000);
  const images = {};
  for (const service of ['backend', 'renderer', 'gateway']) {
    const image = 'madethis-' + service + ':' + RELEASE_ID;
    const result = docker(['image', 'inspect', '--format', '{{.Os}}/{{.Architecture}} {{.Id}}', image]);
    assert.match(result, /^linux\/arm64 sha256:[0-9a-f]{64}$/);
    images[service] = result.split(' ')[1];
    if (reuseImages) assert.equal(images[service], previous.images[service], 'Previous image changed');
  }
  const start = service => compose(['up', '-d', '--no-deps', '--no-build', '--wait', '--wait-timeout', '100', service]);
  if (first) {
    compose(['pull', 'postgres'], '', 600000);
    docker(['volume', 'create', 'madethis-release-data']);
    docker(['volume', 'create', 'madethis-release-photos']);
    start('postgres');
    assert.equal(sql('SELECT NOT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname=$$platform$$) AND ' +
      'NOT EXISTS (SELECT 1 FROM pg_tables WHERE schemaname=$$public$$);', 'postgres'), 't');
    sql(bootstrap(config, 'platform', 'platform_owner', 'platform_app'), 'postgres');
  } else {
    // Never recreate the storage service during an application update.
    compose(['stop', 'gateway', 'renderer', 'backend']);
  }
  const entry = { revision: RELEASE_ID, previous: previous?.revision ?? null, domain: config.BASE_DOMAIN,
    backup: BACKUP_SHA256 ?? null, images, branding, rollback: 'docs/OPERATIONS.md#43-rollback' };
  const audit = result => writeFileSync(join(RELEASE_STATE, 'history.jsonl'),
    JSON.stringify({ ...entry, result, time: new Date().toISOString() }) + '\n', { flag: 'a', mode: 0o600 });
  try {
    if (!rollback) {
      compose(['run', '--rm', '--no-deps', '-T', 'migrate'], '', 300000);
      sql('\\set runtime platform_app\n' + readFileSync('infra/scripts/runtime.sql', 'utf8'));
    }
    entry.schema = version();
    assert.match(entry.schema, /^\d+$/);
    start('backend'); // Health includes a database connection with the restricted role.
    start('renderer'); // Warm the private HTML service before starting Nginx.
    start('gateway'); // Only 127.0.0.1:8180 is published. External ingress stays paused.
    await smoke(8180, config);
    if (rollback) {
      audit('previous release smoke passed'); // Keep the prior record intact. No migrations ran.
    } else {
      writeFileSync(record + '.next', JSON.stringify(entry) + '\n', { mode: 0o600, flag: 'wx' });
      audit('smoke passed');
      renameSync(record + '.next', record); // Never promote a failed candidate to last known good.
    }
    console.log('Private smoke passed. Keep ingress and registration closed for the release gate.');
  } catch (error) {
    try { audit('failed, keep maintenance active'); }
    finally { compose(['stop', 'gateway', 'renderer', 'backend']); } // No down, volume removal or automatic schema downgrade.
    throw error;
  }
}
