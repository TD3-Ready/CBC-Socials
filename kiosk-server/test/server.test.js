import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createApp } from '../server.js';

const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
);

let server, base, dataDir, cookie;

before(async () => {
  dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'cbc-kiosk-'));
  const app = createApp({ dataDir, adminPassword: 'pw', deviceKey: 'tvkey', sessionSecret: 's' });
  await new Promise((r) => { server = app.listen(0, r); });
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => {
  server.close();
  fs.rmSync(dataDir, { recursive: true, force: true });
});

const tv = { 'x-kiosk-key': 'tvkey' };
const json = (body, extra = {}) => ({
  headers: { 'Content-Type': 'application/json', ...(cookie ? { cookie } : {}), ...extra },
  body: JSON.stringify(body),
});

test('manifest requires the kiosk key', async () => {
  assert.equal((await fetch(`${base}/api/manifest`)).status, 401);
  const res = await fetch(`${base}/api/manifest`, { headers: tv });
  assert.equal(res.status, 200);
  const m = await res.json();
  assert.equal(m.settings.streamUrl, 'http://192.168.8.164:8090/cbc.ts');
  assert.deepEqual(m.settings.schedule, [{ days: ['SUN'], start: '10:00', end: '11:15' }]);
  assert.equal(m.settings.signageSeconds, 25);
  assert.match(m.version, /^[0-9a-f]{12}$/);
});

test('admin login rejects a wrong password and accepts the right one', async () => {
  assert.equal((await fetch(`${base}/api/admin/state`)).status, 401);
  assert.equal((await fetch(`${base}/api/admin/login`, { method: 'POST', ...json({ password: 'nope' }) })).status, 401);
  const res = await fetch(`${base}/api/admin/login`, { method: 'POST', ...json({ password: 'pw' }) });
  assert.equal(res.status, 200);
  cookie = res.headers.get('set-cookie').split(';')[0];
  assert.equal((await fetch(`${base}/api/admin/state`, { headers: { cookie } })).status, 200);
});

test('settings are validated', async () => {
  let res = await fetch(`${base}/api/admin/settings`, { method: 'PUT', ...json({ schedule: [{ days: ['SUN'], start: '11:00', end: '10:00' }] }) });
  assert.equal(res.status, 400);
  res = await fetch(`${base}/api/admin/settings`, { method: 'PUT', ...json({ timezone: 'Mars/Base' }) });
  assert.equal(res.status, 400);
  res = await fetch(`${base}/api/admin/settings`, { method: 'PUT', ...json({ announcementSeconds: 8, timezone: 'America/Chicago' }) });
  assert.equal(res.status, 200);
  assert.equal((await res.json()).announcementSeconds, 8);
});

test('announcement upload, order, disable and delete flow into the manifest', async () => {
  const form = new FormData();
  form.append('files', new Blob([PNG]), 'Easter.png');
  form.append('files', new Blob([Buffer.from('not an image')]), 'notes.txt');
  let res = await fetch(`${base}/api/admin/announcements`, { method: 'POST', body: form, headers: { cookie } });
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.deepEqual(body.rejected, ['notes.txt']);
  assert.equal(body.announcements.length, 1);
  const [a] = body.announcements;
  assert.equal(a.name, 'Easter');

  // media is served to TVs with the key, and not without it
  assert.equal((await fetch(`${base}/media/${a.file}`)).status, 401);
  const media = await fetch(`${base}/media/${a.file}`, { headers: tv });
  assert.equal(media.status, 200);
  assert.deepEqual(Buffer.from(await media.arrayBuffer()), PNG);

  let m = await (await fetch(`${base}/api/manifest`, { headers: tv })).json();
  assert.deepEqual(m.announcements, [{ id: a.id, url: `/media/${a.file}` }]);

  await fetch(`${base}/api/admin/announcements/${a.id}`, { method: 'PATCH', ...json({ enabled: false }) });
  m = await (await fetch(`${base}/api/manifest`, { headers: tv })).json();
  assert.equal(m.announcements.length, 0);

  res = await fetch(`${base}/api/admin/announcements/${a.id}`, { method: 'DELETE', headers: { cookie } });
  assert.equal(res.status, 200);
  assert.equal(fs.existsSync(path.join(dataDir, 'media', a.file)), false);
});

test('signage edits and template upload', async () => {
  let res = await fetch(`${base}/api/admin/signage`, {
    method: 'PUT',
    ...json({ title: 'Welcome', items: [{ label: "Men's Sunday School", location: '2nd Floor' }, { label: '', location: '' }] }),
  });
  assert.equal(res.status, 200);
  assert.equal((await res.json()).items.length, 1);

  const form = new FormData();
  form.append('file', new Blob([PNG]), 'template.png');
  res = await fetch(`${base}/api/admin/signage/background`, { method: 'POST', body: form, headers: { cookie } });
  assert.equal(res.status, 200);
  const m = await (await fetch(`${base}/api/manifest`, { headers: tv })).json();
  assert.match(m.signage.background, /^\/media\/[0-9a-f]+\.png$/);
  assert.equal(m.signage.title, 'Welcome');
});

test('heartbeat registers a TV and signage-only reaches the manifest', async () => {
  let res = await fetch(`${base}/api/heartbeat`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...tv },
    body: JSON.stringify({ deviceId: 'abc123', name: 'Lobby', mode: 'signage', appVersion: '1.0' }),
  });
  assert.equal(res.status, 200);
  res = await fetch(`${base}/api/admin/devices/abc123`, { method: 'PATCH', ...json({ signageOnly: true }) });
  assert.equal(res.status, 200);
  const m = await (await fetch(`${base}/api/manifest`, { headers: tv })).json();
  assert.deepEqual(m.devices, { abc123: { signageOnly: true } });
});

test('data survives a restart', () => {
  const app2Data = JSON.parse(fs.readFileSync(path.join(dataDir, 'db.json'), 'utf8'));
  assert.equal(app2Data.settings.announcementSeconds, 8);
  assert.equal(app2Data.devices.abc123.name, 'Lobby');
});
