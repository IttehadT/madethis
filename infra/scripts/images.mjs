/*
 * Build and inspect native ARM64 image archives without a local Docker daemon.
 * Run after a clean Maven verify and Angular production build on a trusted checkout.
 * regctl pulls only the identified runtime layers. It never publishes these archives.
 * Each staging tree contains only the application files copied by its Dockerfile.
 * Keep all output, including temporary layers, under the ignored .local directory.
 * The separate deployment build uses the multi-platform Dockerfile index pins.
 * Inspect each image before export so a laptop architecture cannot slip through.
 */
import { execFileSync } from 'node:child_process'; // Pass an argument array without a command shell.
import { cpSync, mkdirSync, mkdtempDisposableSync, readFileSync, readdirSync } from 'node:fs';
import assert from 'node:assert/strict'; // Stop before export on any mismatch.

const dir = '.local/images';
mkdirSync(dir, { recursive: true }); // Preserve cached, digest-addressed layers between runs.
const run = (...args) => execFileSync('regctl', ['image', ...args], {
  encoding: 'utf8', timeout: 300_000, stdio: ['ignore', 'pipe', 'inherit'],
}).trim(); // Bound slow downloads and keep stderr available for failure diagnosis.

// These are the individual ARM64 manifests inside the reviewed multi-platform indexes.
const images = {
  backend: 'eclipse-temurin@sha256:a86e0b69cacbc82fd737eb6d0a944baba64971f242335c3485133109a42c397c',
  renderer: 'node@sha256:d7c0d0e26a08caae4633b9be54935402065f0fa12746fbeabc4ce59a2e19c365',
  gateway: 'nginx@sha256:cb13fe7d2a995e6bce2c3182a6a0b95fa0622534417d5b92c7c883e28cab48f0',
  db: 'postgres@sha256:cbf115aa75eb3255271dab09143a60428d152d27c182fff6c299c0425dbae7ec',
};
const jars = readdirSync('backend/target').filter(name => /^platform-[\w.-]+\.jar$/.test(name));
assert.equal(jars.length, 1, 'Build one clean Spring Boot JAR first');
// Node 24 disposes only this newly created scratch tree when the module exits, even on failure.
using scratch = mkdtempDisposableSync(dir + '/layer-');
const work = scratch.path; // A previous build must never contribute stale browser files.
const copy = (source, target) => cpSync(source, work + '/' + target, { recursive: true });
copy('backend/target/' + jars[0], 'backend/app/platform.jar');
copy('frontend/dist/renderer', 'renderer/app'); // Only the server bundle, template and handler.
copy('frontend/dist/madethis/browser', 'gateway/usr/share/nginx/html');
copy('infra/nginx.conf.template', 'gateway/etc/nginx/templates/default.conf.template');
assert.ok(readFileSync(work + '/gateway/usr/share/nginx/html/index.html').length);

for (const [service, ref] of Object.entries(images)) {
  const target = 'ocidir://' + dir + '/' + service;
  const base = target + ':base';
  // A disconnected build may use only a previously downloaded, matching digest.
  if (!process.argv.includes('--offline')) {
    run('copy', '--platform', 'linux/arm64', 'docker.io/library/' + ref, base);
  }
  assert.equal(run('digest', base), ref.split('@')[1]);
  const image = service === 'db' ? base : target + ':release';
  if (image !== base) {
    // Keep Nginx's template entrypoint. Set a numeric unprivileged account for Java.
    const options = service === 'backend' ? [
      '--workdir', '/app', '--user', '10001:10001', '--config-cmd=',
      '--config-entrypoint', JSON.stringify(['java', '-Xmx384m', '-jar', '/app/platform.jar']),
    ] : service === 'renderer' ? [
      '--workdir', '/app', '--user', '10001:10001', '--config-cmd=',
      '--config-entrypoint', JSON.stringify(['node','--max-old-space-size=128','/app/server.mjs','--container']),
    ] : [];
    // Windows reports broad default permissions. GNU tar normalizes those on every parent folder too.
    const layer = work + '/' + service + '.tar';
    execFileSync('tar', ['--format=ustar', '--owner=0', '--group=0', '--mode=u=rwX,go=rX',
      '-cf', layer, '-C', work + '/' + service, ...readdirSync(work + '/' + service)], { timeout: 60_000 });
    if (service === 'backend') {
      // First use of a Docker volume inherits the directory owner from the image.
      // Match the Dockerfile so the unprivileged JVM can persist private photos on ARM64.
      mkdirSync(work + '/backend/app/photos');
      execFileSync('tar', ['--format=ustar', '--owner=10001', '--group=10001', '--mode=700',
        '-rf', layer, '-C', work + '/backend', 'app/photos'], { timeout: 60_000 });
      const listing = execFileSync('tar', ['--numeric-owner', '-tvf', layer, 'app/photos/'], {encoding:'utf8'});
      assert.match(listing, /^drwx------\s+10001\/10001\s/);
    }
    run('mod', base, '--create', image, '--to-oci', '--layer-add', 'tar=' + layer, ...options);
  }
  const info = JSON.parse(run('inspect', image)); // Verify the actual result, including inherited defaults.
  assert.equal(info.os + '/' + info.architecture, 'linux/arm64');
  if (service === 'renderer') {
    assert.equal(info.config.User, '10001:10001');
    assert.ok(info.config.Entrypoint.includes('/app/server.mjs'));
  }
  if (service === 'backend') {
    assert.equal(info.config.User, '10001:10001');
    assert.equal(info.config.Entrypoint.at(-1), '/app/platform.jar');
  }
  run('export', image, dir + '/' + service + '.tar', '--name', 'madethis-' + service + ':lab');
  console.log(service, 'linux/arm64', run('digest', image)); // Only nonsecret image references reach stdout.
}
