/*
 * This is the local launcher used by both developers and CI.
 * Start at localSettings to see which files supply the public and private values.
 * The public file holds the one domain, branding and attribution.
 * The local files describe the database and its private development password.
 * Validate names before combining settings so an override cannot enable a live provider.
 * The backend command runs the packaged JAR against loopback PostgreSQL.
 * Compose commands use the same validated settings with an internal service address.
 * Importing this file for a test does not start a process.
 */
/**
 * Local launcher for Compose or a host JVM. Node's dotenv reader handles quoting
 * (author names can include spaces). We reject duplicates before parsing because
 * otherwise the last assignment could silently override an earlier setting.
 */
import { spawnSync } from 'node:child_process'; // Run an executable with an explicit argument list.
// Read settings, prepare the runtime folder and copy the compiled JAR.
import { copyFileSync, mkdirSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path'; // Construct absolute paths.
import { fileURLToPath } from 'node:url'; // Convert a module URL into a filesystem path.
import { parseEnv } from 'node:util'; // Use Node’s dotenv parser for quoted settings.

const root = fileURLToPath(new URL('../../', import.meta.url)); // Move up two directories from this script.
export const publicKeys = [ // Only these keys describe the public installation.
  'BASE_DOMAIN', 'BRAND_NAME', 'BRAND_LOGO', 'COLOR_MODE', 'GLASS_MODE', // Identity and appearance belong to the shared file.
  'AUTHOR_NAME', 'AUTHOR_HANDLE', 'REPOSITORY_NAME', // These keys supply the footer and source link.
];
const runtimeKeys = [ // Keep process and provider switches private to the runtime.
  // Select the environment, database and incoming integrations.
  'APP_ENV', 'DB_URL', 'DB_USER', 'DNS_ENABLED', 'EMAIL_ROUTING_ENABLED',
  'WEBMAIL_SEND_ENABLED', 'MCP_ENABLED', // Keep live mail and MCP disabled. Only the native lab gets a separate loopback flag.
];

/** Each file has a separate allowlist. A mistake must never put a password into public metadata. */
export function readSettings(path, keys) { // Accept one file and its permitted names.
  const contents = readFileSync(path, 'utf8'); // Read as UTF-8 to preserve display names.
  const seen = new Set(); // A set keeps track of keys already encountered.
  for (const line of contents.split(/\r?\n/)) { // Handle both Windows and Unix newlines.
    if (!line.trim() || line.trimStart().startsWith('#')) continue; // Skip empty lines and comments.
    const key = line.match(/^([A-Z][A-Z0-9_]*)=/)?.[1]; // Optional chaining returns undefined for a malformed key.
    if (!keys.includes(key) || seen.has(key)) { // A key must be both approved and new.
      throw new Error('Unexpected or duplicate setting in ' + path); // Report the path without printing its contents.
    }
    seen.add(key); // Remember this name before checking the next line.
  }
  const values = parseEnv(contents); // Convert the complete text into key and value pairs.
  for (const key of keys) { // Now check that each required key was supplied.
    if (!Object.hasOwn(values, key) || (!values[key] && key !== 'BRAND_LOGO')) { // Only the optional logo may be an empty string.
      throw new Error('Missing required setting ' + key); // Identify the missing field without disclosing its value.
    }
    // Guard against a different value already set by the shell.
    if (process.env[key] !== undefined && process.env[key] !== values[key]) {
      throw new Error('Conflicting shell setting ' + key); // Abort a conflict before launching any service.
    }
  }
  return values; // Return only the values this file was allowed to define.
}

/** Resolve a single local domain for Spring and Nginx, even on a rebranded checkout. */
export function localSettings(directory = root) { // Tests can pass a temporary folder. Normal launches use the repository root.
  const identity = readSettings(resolve(directory, 'config/project.env'), publicKeys); // Load public settings using their own list.
  // Load database location and local switches separately.
  const options = readSettings(resolve(directory, '.env.local'), runtimeKeys);
  // Restrict the private file to the expected password key.
  const credentials = readSettings(resolve(directory, '.env.secrets'), ['DB_PASSWORD']);
  const labels = identity.BASE_DOMAIN.split('.'); // Separate the host into DNS labels.
  if (identity.BASE_DOMAIN.length > 253 || labels.length < 2 || // Limit the complete name and require a suffix.
      !/^[a-z]{2,63}$/.test(labels.at(-1)) || // Validate the final label as lowercase letters.
      // Check each individual label and its boundary characters.
      labels.some(label => !/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label))) {
    throw new Error('Invalid BASE_DOMAIN'); // Report the key without exposing the invalid value.
  }
  labels[labels.length - 1] = 'test'; // Replace only the last suffix in memory, leaving the shared source intact.
  if (options.APP_ENV !== 'local' || // The local launcher rejects production mode.
      // Look for any switch set to something other than false.
      runtimeKeys.some(key => key.endsWith('_ENABLED') && options[key] !== 'false')) {
    throw new Error('Local development requires local mode and disabled integrations'); // Fail before a provider can be contacted.
  }
  // Require the Compose hostname and a bounded alphabet for the database name.
  if (!/^jdbc:postgresql:\/\/postgres:5432\/[a-z0-9_]+$/.test(options.DB_URL)) {
    // Do not accidentally point local work at a remote database.
    throw new Error('Local DB_URL must reference the internal PostgreSQL service');
  }
  // Spread the validated groups and override only the effective local hostname.
  return { ...identity, ...options, ...credentials, BASE_DOMAIN: labels.join('.') };
}

// Only explicitly supported actions are forwarded. No shell evaluates config values.
if (import.meta.main) { // Run commands only when Node starts this file directly.
  const settings = localSettings(); // Perform all configuration checks before choosing the operation.
  const action = process.argv[2] ?? 'up'; // Read the command argument with up as the fallback.
  // Build child process settings without modifying the parent terminal.
  const env = { ...process.env, ...settings, DB_NAME: settings.DB_URL.split('/').at(-1) };
  let command = 'docker'; // Compose is the default driver.
  let args; // Arguments depend on the selected operation.
  if (action === 'renderer') {
    // The renderer uses only the public domain, never a database connection or dashboard session.
    command = process.execPath;
    args = ['--max-old-space-size=128',resolve(root,'frontend/dist/renderer/server.mjs')];
  } else if (action === 'backend') { // Use a native JVM for the prepared Windows setup.
    // A native development database is dedicated to this project and listens on loopback.
    // Swap just the internal address for the dedicated local server.
    env.DB_URL = settings.DB_URL.replace('//postgres:5432/', '//127.0.0.1:55438/');
    env.MCP_LOCAL = 'true'; // update: Only the native loopback lab serves the local test client.
    env.BIND_ADDRESS = '127.0.0.1'; // Listen only on this machine.
    env.BRANDING_DIR = resolve(root, 'config/branding'); // Give Spring the approved asset folder.
    // Windows locks a running JAR. Launch a disposable copy so Maven can rebuild target/.
    mkdirSync(resolve(root, '.local'), { recursive: true }); // Create the ignored runtime folder if missing.
    const runtime = resolve(root, '.local/platform.jar'); // Choose a separate JAR so Maven can rebuild the original.
    copyFileSync(resolve(root, 'backend/target/platform-0.1.0.jar'), runtime); // Use the JAR from the last successful build.
    command = 'java'; // Locate Java on PATH.
    args = ['-jar', runtime]; // Start the archive without shell interpolation.
  } else {
    const actions = new Map([ // Map each supported operation to a known argument list.
      ['up', ['up', '--build', '-d', '--wait', '--wait-timeout', '120']], // Build and wait for healthy local containers.
      ['check', ['config', '--quiet']], // Validate the Compose model quietly.
      ['ps', ['ps']], // Inspect service status.
      ['down', ['down']], // Stop the stack while leaving the database volume intact.
    ]);
    // Reject an unknown command before starting a process.
    if (!actions.has(action)) throw new Error('Use up, check, ps, down, backend or renderer');
    // Use the project Compose file and add the selected arguments.
    args = ['compose', '-f', 'infra/compose.yml', ...actions.get(action)];
  }
  // Start from the repository root with the validated environment.
  const childSettings = action === 'renderer' ? {BASE_DOMAIN: settings.BASE_DOMAIN, APP_ENV:'local'} : env;
  const result = spawnSync(command, args, { cwd: root, env: childSettings, stdio: 'inherit' });
  if (result.error) throw result.error; // Report a failure to launch the executable.
  process.exitCode = result.status ?? 1; // Forward the child exit status and treat absence as a failure.
}
