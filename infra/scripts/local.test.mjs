/*
 * These tests load the launcher without starting Java or Docker.
 * Each case creates its own temporary configuration directory.
 * Only checked-in examples supply private test settings.
 * The first case verifies how a local domain is derived.
 * The next checks duplicate values and disabled integrations.
 * The final case confirms that errors never print a password.
 * Cleanup runs even if an assertion fails.
 */
/** Exercise startup decisions with isolated copies, never reading the developer's private settings. */
import assert from 'node:assert/strict'; // Strict comparisons catch changes in type as well as value.
// Create, read and clean temporary test files.
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os'; // Locate the system temporary directory.
import { join } from 'node:path'; // Join paths using the current platform's separator.
import { test } from 'node:test'; // Register independent tests with Node.
import { localSettings } from './local.mjs'; // Import only the settings function.

function fixture(t) { // Receive the test context so cleanup can be scheduled.
  const dir = mkdtempSync(join(tmpdir(), 'madethis-')); // Create a unique folder with a known prefix.
  t.after(() => rmSync(dir, { recursive: true, force: true })); // Remove only this newly allocated fixture when the test finishes.
  mkdirSync(join(dir, 'config')); // Reproduce the public configuration subdirectory.
  for (const [source, target] of [ // Destructure each source and destination pair.
    ['.env.example', '.env.local'], // Use the public runtime template as a local copy.
    ['.env.secrets.example', '.env.secrets'], // Use the disposable password template for this fixture.
    ['config/project.env', 'config/project.env'], // Preserve the public file's relative path.
  ]) { // Run this block once per pair.
    // Copy the selected example into the temporary installation.
    copyFileSync(new URL('../../' + source, import.meta.url), join(dir, target));
  }
  return dir; // Return the folder to the test that owns it.
}

// Check that the actual repository file never needs editing.
test('the last label is replaced once without changing the public source file', t => {
  const dir = fixture(t); // Create this test’s private folder.
  const file = join(dir, 'config/project.env'); // Find the temporary public file.
  // Change one domain line in memory using a multiline pattern.
  const contents = readFileSync(file, 'utf8').replace(/^BASE_DOMAIN=.*$/m, 'BASE_DOMAIN=my.example.org');
  writeFileSync(file, contents); // Write the example only to the test directory.
  assert.equal(localSettings(dir).BASE_DOMAIN, 'my.example.test'); // Keep every label except the final suffix.
  assert.equal(readFileSync(file, 'utf8'), contents); // Verify that loading performed no file write.
});

// Exercise the three different key ownership errors.
test('reject duplicate keys, cross-file overrides and unsafe local flags', t => {
  const dir = fixture(t); // Start with a fresh installation.
  const file = join(dir, '.env.local'); // Select its runtime file.
  const original = readFileSync(file, 'utf8'); // Remember the initial content for each case.
  // Try a repeated key and two keys from other files.
  for (const invalid of ['APP_ENV=production', 'BASE_DOMAIN=other.test', 'DB_PASSWORD=other']) {
    writeFileSync(file, original + '\n' + invalid); // Append one invalid assignment at a time.
    assert.throws(() => localSettings(dir), /Unexpected or duplicate/); // The loader must throw before starting anything.
  }
  writeFileSync(file, original.replace('MCP_ENABLED=false', 'MCP_ENABLED=true')); // Attempt to enable a provider in a local file.
  assert.throws(() => localSettings(dir), /disabled integrations/); // The launcher must reject that flag.
});

// Verify error handling with a deliberately conflicting fake credential.
test('a shell conflict fails without echoing a credential', t => {
  const dir = fixture(t); // Use an isolated copy of the templates.
  const previous = process.env.DB_PASSWORD; // Keep the original process setting for cleanup.
  try { // The finally block runs even if the assertion fails.
    process.env.DB_PASSWORD = 'never-print-this'; // Set a synthetic value inside this process only.
    // Compare the entire safe error message.
    assert.throws(() => localSettings(dir), { message: 'Conflicting shell setting DB_PASSWORD' });
  } finally { // Restore the shell state as seen by the next test.
    if (previous === undefined) delete process.env.DB_PASSWORD; // Remove a temporary key if it was initially absent.
    else process.env.DB_PASSWORD = previous; // Otherwise restore its previous value.
  }
});
