/*
 * Run after the Angular compiler has checked and emitted the public component.
 * Bundle only server dependencies and the shared sheet into a Node module.
 * Compile the same global tokens used by the private preview.
 * Inline trusted CSS at build time. All personal text arrives later via Angular.
 * The small HTTP entry needs only built assets, without a production package install.
 * Missing templates or dependencies stop the build before deployment.
 */
import { build } from 'esbuild';
import { compile } from 'sass';
import { copyFileSync, writeFileSync } from 'node:fs';

const dir = 'dist/renderer/';
await build({
  entryPoints: ['dist/render-compiled/renderer/render.js'],
  outfile: dir + 'render.mjs',
  bundle: true,
  platform: 'node',
  target: 'node24',
  format: 'esm',
  banner: {
    js: "import { createRequire } from 'node:module';const require=createRequire(import.meta.url);",
  },
  minify: true,
  legalComments: 'external',
});
const css = compile('renderer/site.scss', { style: 'compressed' }).css;
writeFileSync(
  dir + 'page.html',
  `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title></title><style>${css}</style></head><body><app-hosted></app-hosted></body></html>`,
);
copyFileSync('renderer/server.mjs', dir + 'server.mjs');
