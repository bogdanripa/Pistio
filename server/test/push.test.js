// Push sending without the network: fake APNs and FCM transports.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { createPush, logPushes, pushConfig, fcmAccount } from '../push.js';

const quietLog = { log() {}, error() {} };
const ecKey = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' }).privateKey.export({ type: 'pkcs8', format: 'pem' });
const rsaKey = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ type: 'pkcs8', format: 'pem' });
const account = { client_email: 'push@test.iam.gserviceaccount.com', private_key: rsaKey, project_id: 'pistio-test' };

test('off without credentials: nothing is sent, nothing throws', async () => {
  let called = 0;
  const p = createPush({ env: {}, log: quietLog, fetchImpl: async () => { called++; }, apnsRequest: async () => { called++; } });
  assert.deepEqual(p.enabled, { apns: false, fcm: false });
  const r = await p.send([{ token: 'a', platform: 'ios' }, { token: 'b', platform: 'android' }], { title: 't', body: 'b' });
  assert.deepEqual(r, { sent: 0, gone: [], skipped: 2, failed: 0 });
  assert.equal(called, 0);
});

test('config: .p8 with escaped newlines, service account as JSON or base64', () => {
  const c = pushConfig({ APNS_KEY_ID: 'K', APNS_PRIVATE_KEY: ecKey.replace(/\n/g, '\\n') });
  assert.equal(c.apns.teamId, 'Y6SUP9Q5H2');
  assert.equal(c.apns.topic, 'app.pistio.ios');
  assert.ok(c.apns.key.includes('\n'));
  assert.equal(fcmAccount(JSON.stringify(account)).project_id, 'pistio-test');
  assert.equal(fcmAccount(Buffer.from(JSON.stringify(account)).toString('base64')).project_id, 'pistio-test');
  assert.equal(fcmAccount('nonsense'), null);
});

test('config: .p8 as base64 of the whole file (APNS_KEY_P8_B64)', () => {
  const c = pushConfig({ APNS_KEY_ID: 'K', APNS_KEY_P8_B64: Buffer.from(ecKey).toString('base64'), APNS_TEAM_ID: 'T' });
  assert.equal(c.apns.key, ecKey);
  assert.equal(c.apns.teamId, 'T');
  assert.equal(pushConfig({ APNS_KEY_ID: 'K' }).apns, null);
  assert.equal(pushConfig({ FCM_SERVICE_ACCOUNT_B64: Buffer.from(JSON.stringify(account)).toString('base64') }).fcm.project_id, 'pistio-test');
});

test('APNs: sandbox vs production host, quiet while skiing, gone tokens reported', async () => {
  const calls = [];
  const p = createPush({
    env: { APNS_KEY_ID: 'KEY123', APNS_PRIVATE_KEY: ecKey }, log: quietLog,
    apnsRequest: async (host, path, headers, body) => {
      calls.push({ host, path, headers, body: JSON.parse(body) });
      return path.endsWith('/dead') ? { status: 410, body: '{"reason":"Unregistered"}' } : { status: 200, body: '' };
    },
  });
  const r = await p.send([{ token: 'dev', platform: 'ios', env: 'sandbox' }, { token: 'dead', platform: 'ios', env: 'production' }],
    { title: 'Bogdan wants to be your friend', body: 'Open Pistio', quiet: true, data: { kind: 'friend_request', requestId: 'r1' } });
  assert.deepEqual(r, { sent: 1, gone: ['dead'], skipped: 0, failed: 0 });
  assert.equal(calls[0].host, 'api.sandbox.push.apple.com');
  assert.equal(calls[1].host, 'api.push.apple.com');
  assert.equal(calls[0].headers['apns-topic'], 'app.pistio.ios');
  assert.match(calls[0].headers.authorization, /^bearer ey/);
  assert.equal(calls[0].body.aps.alert.title, 'Bogdan wants to be your friend');
  assert.equal(calls[0].body.aps['interruption-level'], 'passive');
  assert.equal(calls[0].body.aps.sound, undefined);
  assert.equal(calls[0].body.requestId, 'r1');
});

test('FCM: OAuth once, data-only message, unregistered token reported', async () => {
  const calls = [];
  const fetchImpl = async (url, opts) => {
    calls.push({ url, opts });
    if (url.includes('oauth2')) return new Response(JSON.stringify({ access_token: 'at', expires_in: 3600 }), { status: 200 });
    const msg = JSON.parse(opts.body).message;
    if (msg.token === 'dead') return new Response('{"error":{"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}', { status: 404 });
    return new Response('{}', { status: 200 });
  };
  const p = createPush({ env: { FCM_SERVICE_ACCOUNT: JSON.stringify(account) }, fetchImpl, log: quietLog });
  const r = await p.send([{ token: 'live', platform: 'android' }, { token: 'dead', platform: 'android' }],
    { title: 'T', body: 'B', data: { kind: 'friend_request', requestId: 'r1' } });
  assert.deepEqual(r, { sent: 1, gone: ['dead'], skipped: 0, failed: 0 });
  assert.equal(calls.filter((c) => c.url.includes('oauth2')).length, 1);
  const send = calls.find((c) => c.url.includes('pistio-test/messages:send'));
  assert.equal(send.opts.headers.authorization, 'Bearer at');
  const msg = JSON.parse(send.opts.body).message;
  assert.equal(msg.notification, undefined);
  assert.deepEqual(msg.data, { kind: 'friend_request', requestId: 'r1', title: 'T', body: 'B', quiet: '0' });
});

test('a refused or broken send counts as failed, and the message log line adds phones up without names or words', async () => {
  const p = createPush({
    env: { APNS_KEY_ID: 'KEY123', APNS_PRIVATE_KEY: ecKey }, log: quietLog,
    apnsRequest: async (host, path) => {
      if (path.endsWith('/broken')) throw new Error('apns timeout');
      return path.endsWith('/refused') ? { status: 403, body: '{"reason":"InvalidProviderToken"}' } : { status: 200, body: '' };
    },
  });
  const r = await p.send(['ok', 'refused', 'broken'].map((token) => ({ token, platform: 'ios' })), { title: 'Ana', body: 'Lunch?' });
  assert.deepEqual(r, { sent: 1, gone: [], skipped: 0, failed: 2 });
  const lines = [];
  logPushes({ log: (...a) => lines.push(a.join(' ')) }, 'message', 4, [r, { sent: 0, gone: ['x'], skipped: 0, failed: 0 }], false);
  assert.deepEqual(lines, ['push: message {"phones":4,"sent":1,"gone":1,"failed":2,"skipped":0,"quiet":false}']);
});
