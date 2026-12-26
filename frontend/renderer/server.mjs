/*
 * Nginx forwards only wildcard GET and HEAD requests to this internal process.
 * The client can select a single validated label, never a destination or path.
 * Fetch the approved projection from the fixed Spring service without credentials.
 * Reject malformed or oversized responses before handing them to Angular.
 * Bounded concurrency and timeouts protect the shared machine.
 * Response bodies, request URLs and error details never enter application logs.
 * The browser receives static HTML only. Publication changes take effect on reload.
 */
import { createServer, request } from 'node:http';
import { readFileSync } from 'node:fs';
import { render } from './render.mjs';

const template = readFileSync(new URL('./page.html', import.meta.url), 'utf8');
const domain = process.env.BASE_DOMAIN;
const production = process.env.APP_ENV === 'production';
const network = process.argv.includes('--container');
const port = Number(process.env.RENDER_PORT ?? 4000);
const backend = network ? 'backend' : '127.0.0.1';
const backendPort = network ? 8081 : Number(process.env.LOCAL_SPRING_PORT ?? 8081);
if (!domain || !/^[a-z0-9.-]+$/.test(domain)) throw new Error('Missing installation domain');
let active = 0;

// Request timeout includes connection and body transfer. Ignore redirects and never follow a Location.
function readPage(host) {
  return new Promise((resolve, reject) => {
    const req = request(
      {
        hostname: backend,
        port: backendPort,
        path: '/internal/public-cv',
        headers: { Host: host, Accept: 'application/json' },
        signal: AbortSignal.timeout(3500),
      },
      (res) => {
        if (res.statusCode !== 200) {
          res.resume();
          resolve({ status: res.statusCode });
          return;
        }
        const chunks = [];
        let size = 0;
        res.on('error', reject);
        res.on('data', (chunk) => {
          size += chunk.length;
          if (size > 512 * 1024) res.destroy(new Error('Oversized public copy'));
          else chunks.push(chunk);
        });
        res.on('end', () => {
          try {
            resolve({ status: 200, page: JSON.parse(Buffer.concat(chunks).toString('utf8')) });
          } catch {
            reject(new Error('Invalid public copy'));
          }
        });
      },
    );
    req.on('error', reject);
    req.end();
  });
}

const server = createServer(
  { maxHeaderSize: 8192, headersTimeout: 5000, requestTimeout: 6000 },
  async (req, res) => {
    const reply = (status, text, index = false) => {
      res.writeHead(status, {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'no-store',
        'Referrer-Policy': 'no-referrer',
        'X-Content-Type-Options': 'nosniff',
        'X-Robots-Tag': index ? 'index, follow' : 'noindex, nofollow',
        'Content-Security-Policy':
          "default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
      });
      res.end(req.method === 'HEAD' ? '' : text);
    };
    if (req.url?.split('?')[0] !== '/' || !['GET', 'HEAD'].includes(req.method))
      return reply(404, 'Site unavailable.');
    const host = req.headers.host?.toLowerCase() ?? '';
    const label = host.split('.')[0];
    const base = domain + (production ? '' : ':8080');
    const expected = label + '.' + base;
    if (
      req.headersDistinct.host?.length !== 1 ||
      'forwarded' in req.headers ||
      'x-forwarded-host' in req.headers ||
      !/^[a-z0-9][a-z0-9-]{1,30}[a-z0-9]$/.test(label) ||
      (host !== expected && !(production && host === expected + ':443'))
    )
      return reply(403, 'Site unavailable.');
    if (active >= 6) return reply(503, 'Please try again later.');
    active++;
    try {
      const { status, page } = await readPage(expected);
      if (status !== 200)
        return reply([403, 404].includes(status) ? status : 503, 'Site unavailable.');
      const scheme = production ? 'https://' : 'http://';
      const canonical = scheme + expected + '/';
      const report = scheme + base + '/account/report?handle=' + encodeURIComponent(label);
      const html = await render({ ...page, canonical, report }, template);
      reply(200, html, page.document?.settings.indexable === true);
    } catch {
      reply(503, 'Please try again later.');
    } finally {
      active--;
    }
  },
);
server.maxConnections = 48;
server.listen(port, network ? '0.0.0.0' : '127.0.0.1');
