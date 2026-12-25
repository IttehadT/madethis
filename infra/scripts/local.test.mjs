/** Exercise startup decisions with isolated copies, never reading the developer's private settings. */
import assert from 'node:assert/strict';
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { localSettings } from './local.mjs';

function fixture(t) {
  const dir = mkdtempSync(join(tmpdir(), 'madethis-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  mkdirSync(join(dir, 'config'));
  for (const [source, target] of [
    ['.env.example', '.env.local'],
    ['.env.secrets.example', '.env.secrets'],
    ['config/project.env', 'config/project.env'],
  ]) {
    copyFileSync(new URL('../../' + source, import.meta.url), join(dir, target));
  }
  return dir;
}

test('the last label is replaced once without changing the public source file', t => {
  const dir = fixture(t);
  const file = join(dir, 'config/project.env');
  const contents = readFileSync(file, 'utf8').replace(/^BASE_DOMAIN=.*$/m, 'BASE_DOMAIN=my.example.org');
  writeFileSync(file, contents);
  assert.equal(localSettings(dir).BASE_DOMAIN, 'my.example.test');
  assert.equal(readFileSync(file, 'utf8'), contents);
});

test('reject duplicate keys, cross-file overrides and unsafe local flags', t => {
  const dir = fixture(t);
  const file = join(dir, '.env.local');
  const original = readFileSync(file, 'utf8');
  for (const invalid of ['APP_ENV=production', 'BASE_DOMAIN=other.test', 'DB_PASSWORD=other']) {
    writeFileSync(file, original + '\n' + invalid);
    assert.throws(() => localSettings(dir), /Unexpected or duplicate/);
  }
  writeFileSync(file, original.replace('MCP_ENABLED=false', 'MCP_ENABLED=true'));
  assert.throws(() => localSettings(dir), /disabled integrations/);
});

test('a shell conflict fails without echoing a credential', t => {
  const dir = fixture(t);
  const previous = process.env.DB_PASSWORD;
  try {
    process.env.DB_PASSWORD = 'never-print-this';
    assert.throws(() => localSettings(dir), { message: 'Conflicting shell setting DB_PASSWORD' });
  } finally {
    if (previous === undefined) delete process.env.DB_PASSWORD;
    else process.env.DB_PASSWORD = previous;
  }
});
