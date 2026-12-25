/*
 * Give the Worker a synthetic envelope, an in-memory stream and a fake API.
 * No test resolves an Internet host, writes an external rule or sends email.
 * Restore fetch automatically after each test with Node's scoped mock.
 * Check the actual headers, destination and the number of stream accesses.
 * Failure cases separate an inactive alias from a temporary routing outage.
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import worker from './worker.mjs';

const env = {BASE_DOMAIN:'profiles.test',MAIL_WORKER_SHARED_SECRET:'test-only'};
const envelope = () => ({to:'alice@profiles.test',from:'sender@example.org',rawSize:5,
  raw:new Response('hello').body});

test('one event and one stream reach only the configured app', async t => {
  const calls = [];
  const ids = new Set();
  t.mock.method(globalThis,'fetch',async (url,options) => {
    assert.ok(url.startsWith('https://profiles.test/internal/mail/'));
    assert.equal(options.redirect,'error');
    assert.equal(options.headers['X-Mail-Key'],env.MAIL_WORKER_SHARED_SECRET);
    ids.add(options.headers['X-Event-Id']);
    calls.push(url.split('/').at(-1));
    if (options.body) assert.equal(await new Response(options.body).text(),'hello');
    return Response.json({revision:2,destination:'verified@example.org',permit:true});
  });
  const mail = envelope();
  mail.forward = t.mock.fn(async to => assert.equal(to,'verified@example.org'));
  await worker.email(mail,env);
  assert.deepEqual(calls,['resolve','inbound','forward-status','forward-status']);
  assert.equal(ids.size,1);
  assert.equal(mail.forward.mock.callCount(),1);
});

test('reject only confirmed inactive routes, propagate a lookup outage',async t => {
  const mail = envelope();
  mail.setReject = t.mock.fn();
  let status=410;
  t.mock.method(globalThis,'fetch',async () => new Response(null,{status}));
  await worker.email(mail,env);
  status=503;
  await assert.rejects(worker.email(mail,env));
  assert.equal(mail.setReject.mock.callCount(),1);
});

test('oversize skips app storage, refreshes a stale permit and records ambiguity once',async t => {
  const mail=envelope();
  mail.rawSize=2097153;
  const calls=[];
  t.mock.method(globalThis,'fetch',async (url,{body,headers}) => {
    assert.equal(body,null); // Forward the original even when it cannot fit the website inbox.
    calls.push(headers['X-Forward-State'] || url.split('/').at(-1));
    if (calls.length===3) return new Response(null,{status:409});
    return Response.json({revision:3,destination:'verified@example.org',permit:true});
  });
  mail.forward=t.mock.fn(async () => {throw new Error('timeout');});
  await assert.rejects(worker.email(mail,env),/unknown/);
  assert.deepEqual(calls,['resolve','inbound','FORWARDING','resolve','FORWARDING','UNCERTAIN']);
  assert.equal(mail.forward.mock.callCount(),1);
});

test('a duplicate receipt cannot send a second copy',async t => {
  t.mock.method(globalThis,'fetch',async () => Response.json({permit:false,revision:1}));
  const mail=envelope();
  mail.forward=t.mock.fn();
  await worker.email(mail,env);
  assert.equal(mail.forward.mock.callCount(),0);
});
