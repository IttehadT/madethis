/*
 * Rehearse a closed upgrade using real PostgreSQL, the packaged JAR and Nginx.
 * Only the documented loopback test server may host this synthetic database.
 * Each attempt gets new, independent roles. Revoke their logins when finished.
 * Deliberately invalidate a migration checksum in the disposable copy only.
 * Prove the old service still responds, then correct the fixture and rebrand.
 * The same account ID, hosted claim and unrelated DNS row must survive.
 * Use no provider accounts, public hosts, production credentials or Docker daemon.
 */
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { spawn, spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, unlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { bootstrap, probe, render, settings, smoke } from './release.mjs';
import { publicKeys } from './local.mjs';

const { PGHOST, PGPORT, PGUSER, PGDATABASE, PATH, SystemRoot, TEMP } = process.env;
assert.deepEqual([PGHOST, PGPORT, PGUSER, PGDATABASE], ['127.0.0.1', '55438', 'madethis_local', 'madethis_test']);
const id = randomBytes(6).toString('hex');
const database = 'upgrade_' + id, owner = 'owner_' + id, app = 'web_' + id;
const dir = mkdtempSync(resolve('.local/release-'));
const secret = resolve(tmpdir(), 'release-' + id + '.env');
const read = path => readFileSync(path, 'utf8');
const run = (name, args, options = {}) => {
  const result = spawnSync(name, args, { windowsHide: true, timeout: 60000, encoding: 'utf8', ...options });
  if (result.status !== 0) throw new Error(name + ' failed. Check the local test prerequisites.');
  return result.stdout.trim();
};
const db = (input, role = PGUSER) => run('psql', ['-XqAt', '-v', 'ON_ERROR_STOP=1', '-U', role, '-d', database],
  { input, env: { ...process.env, PGPASSWORD: role === owner ? first.MIGRATION_PASSWORD : process.env.PGPASSWORD } });

// Generate ephemeral credentials. Never read the operator's secret file for this test.
const keys = ['BOOTSTRAP_PASSWORD', 'MIGRATION_PASSWORD', 'DB_PASSWORD'];
writeFileSync(secret, keys.map(k => k + '=' + randomBytes(32).toString('hex')).join('\n'), { flag: 'wx', mode: 0o600 });
function identity(name) {
  const path = resolve(dir, name + '.env');
  const content = read('config/project.env').replace(/^BASE_DOMAIN=.*$/m, 'BASE_DOMAIN=' + name + '.example')
    .replace(/^BRAND_NAME=.*$/m, 'BRAND_NAME=' + name).replace(/^BRAND_LOGO=.*$/m, 'BRAND_LOGO=');
  writeFileSync(path, content);
  return settings(path, secret);
}
let first, next;
try {
  first = identity('alpha');
  next = identity('bravo');
  assert.throws(() => identity('bad..host'), /Invalid deployment domain/);
  const bad = resolve(dir, 'duplicate.env');
  writeFileSync(bad, read(resolve(dir, 'alpha.env')) + '\nBASE_DOMAIN=other.example\n');
  assert.throws(() => settings(bad, secret), /duplicate/);
  // A copied development password or one password reused across all roles must stop preflight.
  const valid = resolve(dir, 'alpha.env');
  for (const password of ['local_demo_only', randomBytes(32).toString('hex')]) {
    writeFileSync(secret, keys.map(k => k + '=' + password).join('\n'));
    assert.throws(() => settings(valid, secret), /distinct/);
  }
} finally {
  unlinkSync(secret); // Only this uniquely created synthetic file.
}

const jar = ['-Xmx384m', '-jar', 'backend/target/platform-0.1.0.jar'];
const base = { PATH, SystemRoot, TEMP, DB_URL: 'jdbc:postgresql://127.0.0.1:55438/' + database };
function migrate(expectSuccess) {
  const result = spawnSync('java', [...jar, '--migrate'], { windowsHide: true, timeout: 60000, encoding: 'utf8',
    env: { ...base, DB_USER: owner, DB_PASSWORD: first.MIGRATION_PASSWORD } });
  if (expectSuccess) assert.equal(result.status, 0, 'Owner migration failed');
  else {
    assert.equal(result.status, 1);
    assert.match(result.stdout + result.stderr, /checksum mismatch/i); // A generic process error cannot satisfy the test.
  }
}

// Start the same closed production configuration used by release.yml, bound to loopback only.
async function serve(config, offset, verify) {
  const backendPort = 18281 + offset, gatewayPort = 18291 + offset;
  const env = { ...base, CV_MEDIA_DIR: resolve(dir,'photos'), APP_ENV: 'production', SPRING_FLYWAY_ENABLED: 'false', PLATFORM_SCHEDULE: 'false',
    DB_USER: app, DB_PASSWORD: config.DB_PASSWORD, SERVER_PORT: String(backendPort), BIND_ADDRESS: '127.0.0.1' };
  for (const key of publicKeys) env[key] = config[key]; // Exclude both privileged passwords.
  const backend = spawn('java', jar, { env, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
  let diagnostic = '';
  const capture = chunk => { diagnostic = (diagnostic + chunk).slice(-16000); };
  backend.stdout.on('data', capture);
  backend.stderr.on('data', capture);
  const cwd = resolve(dir, config.BRAND_NAME + '-' + offset);
  mkdirSync(resolve(cwd, 'logs'), { recursive: true });
  mkdirSync(resolve(cwd, 'temp')); // The Windows distribution creates its per-request subfolders here.
  const file = resolve(cwd, 'nginx.conf');
  const nginx = process.env.NGINX_BIN ?? 'nginx';
  const args = ['-p', cwd.replaceAll('\\', '/') + '/', '-c', 'nginx.conf'];
  // Use a separate renderer per release, including a rebrand or rollback.
  const renderPort=18301+offset;
  const renderer=spawn(process.execPath,['frontend/dist/renderer/server.mjs'],{
    env:{BASE_DOMAIN:config.BASE_DOMAIN,APP_ENV:'production',LOCAL_SPRING_PORT:String(backendPort),RENDER_PORT:String(renderPort)},
    windowsHide:true,stdio:'ignore',
  });
  let gateway;
  try {
    for (let remaining = 120; remaining > 0; remaining--) {
      if (backend.exitCode !== null) {
        const causes = diagnostic.match(/^Caused by: [\w.$]+/gm);
        throw new Error('Spring failed to start ' + causes?.join(' '));
      }
      const reply = await probe(backendPort, '127.0.0.1:8081', '/actuator/health/readiness').catch(() => null);
      if (reply?.status === 200) break;
      if (remaining === 1) throw new Error('Backend readiness timed out');
      await sleep(500);
    }
    const routes = render(config.BASE_DOMAIN).replaceAll('listen 8080', 'listen 127.0.0.1:' + gatewayPort)
      .replaceAll('http://renderer:4000','http://127.0.0.1:'+renderPort)
      .replaceAll('http://backend:8081', 'http://127.0.0.1:' + backendPort)
      .replaceAll('/usr/share/nginx/html', '"' + resolve('frontend/dist/madethis/browser').replaceAll('\\', '/') + '"');
    writeFileSync(file, 'daemon off; events {} http {\n' + routes + '\n}');
    run(nginx, [...args, '-t'], { cwd });
    gateway = spawn(nginx, args, { cwd, windowsHide: true, stdio: 'ignore' });
    await sleep(900);
    assert.equal(gateway.exitCode, null, 'Private Nginx did not start');
    await smoke(gatewayPort, config);
    await verify(gatewayPort);
  } finally {
    if(renderer.exitCode===null) renderer.kill();
    backend.kill(); // Only this test's child, never the running developer preview.
    if (gateway && gateway.exitCode === null) run(nginx, [...args, '-s', 'quit'], { cwd });
  }
}

const empty = resolve(dir, 'empty.env');
writeFileSync(empty, '');
run(process.env.COMPOSE_BIN ?? 'docker-compose', ['--env-file', empty, '-f', 'infra/release.yml',
  '--profile', 'migration', 'config', '--quiet'], { env: { ...base, ...first, RELEASE_ID: id } });
console.log('Validated metadata and the closed Compose model');
run('createdb', ['--maintenance-db=postgres', '--template=template0', database]);
db(bootstrap(first, database, owner, app));
try {
  migrate(true);
  db('\\set runtime ' + app + '\n' + read('infra/scripts/runtime.sql'), owner);
  assert.equal(db("SELECT hold_signup AND hold_mcp AND hold_send AND hold_alias AND hold_external FROM platform.controls"), 't');
  // Check actual denial under the app login, even for a statement affecting no rows.
  for (const text of ['DELETE FROM platform.user_roles', 'UPDATE platform.controls SET hold_signup=false',
    'CREATE TABLE platform.forbidden(id int)', 'DELETE FROM public.flyway_schema_history']) {
    const denied = spawnSync('psql', ['-Xq', '-v', 'ON_ERROR_STOP=1', '-U', app, '-d', database], {
      input: text, encoding: 'utf8', windowsHide: true, timeout: 5000, env: { ...process.env, PGPASSWORD: first.DB_PASSWORD },
    });
    assert.match(denied.stderr, /permission denied/);
  }
  db("INSERT INTO platform.users(email,email_verified_at,status) VALUES ('sample@invalid.example',now(),'ACTIVE');" +
    "INSERT INTO platform.handles(handle,user_id) SELECT 'probe',id FROM platform.users;" +
    "INSERT INTO platform.simulated_dns(scope,name,type,value,marker) VALUES (gen_random_uuid(),'other.example','TXT','untouched','foreign');");
  const state = "SELECT h.id,h.user_id,h.handle,h.status,d.id,d.name,d.value FROM platform.handles h CROSS JOIN platform.simulated_dns d";
  const before = db(state);
  assert.ok(before.includes('probe|ACTIVE') && before.endsWith('|other.example|untouched'));
  const latest = " FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1";
  const checksum = Number(db('SELECT checksum' + latest));
  assert.ok(Number.isInteger(checksum) && checksum !== 0);
  const change = 'UPDATE flyway_schema_history SET checksum=';
  const where = ' WHERE installed_rank=(SELECT installed_rank' + latest + ')';
  await serve(first, 0, async port => {
    db(change + '0' + where); // The disposable fixture alone contains this intentionally inconsistent version.
    try { migrate(false); } finally { db(change + checksum + where); }
    await smoke(port, first); // The candidate never took over. The previous service still answers.
    assert.equal(db(state), before);
    console.log('Checksum failure stopped upgrade. Previous gateway and records survived.');
    migrate(true); // A repeat with matching history should leave the same schema.
    await serve(next, 1, async candidate => {
      assert.equal((await probe(candidate, first.BASE_DOMAIN, '/api/v1/config')).status, 421);
      assert.equal((await probe(candidate, 'probe.' + next.BASE_DOMAIN, '/')).status, 200);
      assert.equal(db(state), before);
      assert.equal(Number(db('SELECT checksum' + latest)), checksum);
      console.log('Rebrand, hosted route, isolation and restricted permissions passed on ' + database);
    });
  });
  // Return to the prior branding after both processes exit. Reuse the same storage without running Flyway.
  await serve(first, 2, async restored => {
    assert.equal((await probe(restored, next.BASE_DOMAIN, '/api/v1/config')).status, 421);
    assert.equal((await probe(restored, 'probe.' + first.BASE_DOMAIN, '/')).status, 200);
    assert.equal(db(state), before);
    console.log('Previous configuration restarted successfully without a schema downgrade.');
  });
} finally {
  db('ALTER ROLE ' + app + ' NOLOGIN; ALTER ROLE ' + owner + ' NOLOGIN;');
}
