import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import express from 'express';
import multer from 'multer';
import { Store } from './lib/store.js';
import { createAuth } from './lib/auth.js';
import { validateSettings, validateSignage, ValidationError } from './lib/validate.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const MAX_DEVICES = 100;

/** Detect image type from the file's first bytes, not from its name. */
function imageExt(buf) {
  if (buf.length >= 3 && buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff) return '.jpg';
  if (buf.length >= 8 && buf.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]))) return '.png';
  if (buf.length >= 12 && buf.toString('ascii', 0, 4) === 'RIFF' && buf.toString('ascii', 8, 12) === 'WEBP') return '.webp';
  return null;
}

export function createApp({ dataDir, adminPassword, sessionSecret, deviceKey, secureCookies = false }) {
  const store = new Store(dataDir);
  const auth = createAuth({ adminPassword, sessionSecret, deviceKey, secureCookies });
  const upload = multer({ storage: multer.memoryStorage(), limits: { fileSize: 25 * 1024 * 1024, files: 30 } });

  const app = express();
  app.set('trust proxy', 1);
  app.disable('x-powered-by');
  app.use(express.json({ limit: '200kb' }));

  app.get('/healthz', (_req, res) => res.send('ok'));

  // ---------- TV feed ----------
  app.get('/api/manifest', auth.requireDeviceOrAdmin, (_req, res) => {
    res.set('Cache-Control', 'no-store').json(store.manifest());
  });

  app.post('/api/heartbeat', auth.requireDeviceOrAdmin, (req, res) => {
    const { deviceId, name, mode, appVersion, manifestVersion } = req.body ?? {};
    if (typeof deviceId !== 'string' || !/^[\w-]{4,64}$/.test(deviceId)) {
      return res.status(400).json({ error: 'deviceId required' });
    }
    const devices = store.data.devices;
    if (!devices[deviceId] && Object.keys(devices).length >= MAX_DEVICES) {
      return res.status(429).json({ error: 'Too many devices registered' });
    }
    const prev = devices[deviceId] ?? { signageOnly: false };
    devices[deviceId] = {
      ...prev,
      // A name typed in the admin wins over the one the TV reports.
      name: prev.nameLocked ? prev.name : String(name ?? prev.name ?? 'TV').slice(0, 60),
      mode: String(mode ?? '').slice(0, 20),
      appVersion: String(appVersion ?? '').slice(0, 20),
      manifestVersion: String(manifestVersion ?? '').slice(0, 20),
      lastSeen: new Date().toISOString(),
    };
    store.save();
    res.json({ ok: true });
  });

  app.use(
    '/media',
    auth.requireDeviceOrAdmin,
    express.static(store.mediaDir, { immutable: true, maxAge: '365d', fallthrough: false }),
  );

  // ---------- Admin ----------
  app.post('/api/admin/login', auth.login);
  app.post('/api/admin/logout', auth.logout);

  const admin = express.Router();
  admin.use(auth.requireAdmin);

  admin.get('/state', (_req, res) => {
    res.set('Cache-Control', 'no-store').json({ ...store.data, manifestVersion: store.manifest().version });
  });

  admin.put('/settings', (req, res) => {
    store.data.settings = validateSettings(req.body ?? {}, store.data.settings);
    store.save();
    res.json(store.data.settings);
  });

  admin.put('/signage', (req, res) => {
    store.data.signage = validateSignage(req.body ?? {}, store.data.signage);
    store.save();
    res.json(store.data.signage);
  });

  admin.post('/signage/background', upload.single('file'), (req, res) => {
    const ext = req.file && imageExt(req.file.buffer);
    if (!ext) return res.status(400).json({ error: 'Upload a JPG, PNG or WebP image' });
    const old = store.data.signage.background;
    store.data.signage.background = store.saveMedia(req.file.buffer, ext);
    store.save();
    if (old !== store.data.signage.background) store.removeMediaIfUnused(old);
    res.json(store.data.signage);
  });

  admin.delete('/signage/background', (_req, res) => {
    const old = store.data.signage.background;
    store.data.signage.background = null;
    store.save();
    store.removeMediaIfUnused(old);
    res.json(store.data.signage);
  });

  admin.post('/announcements', upload.array('files', 30), (req, res) => {
    const files = req.files ?? [];
    if (files.length === 0) return res.status(400).json({ error: 'No files uploaded' });
    const rejected = [];
    for (const f of files) {
      const ext = imageExt(f.buffer);
      if (!ext) {
        rejected.push(f.originalname);
        continue;
      }
      store.data.announcements.push({
        id: crypto.randomUUID(),
        file: store.saveMedia(f.buffer, ext),
        name: path.parse(f.originalname).name.slice(0, 80),
        enabled: true,
        createdAt: new Date().toISOString(),
      });
    }
    store.save();
    res.json({ announcements: store.data.announcements, rejected });
  });

  admin.put('/announcements/order', (req, res) => {
    const ids = req.body?.ids;
    const current = store.data.announcements;
    if (!Array.isArray(ids) || ids.length !== current.length || !current.every((a) => ids.includes(a.id))) {
      return res.status(400).json({ error: 'Order must list every announcement once' });
    }
    store.data.announcements = ids.map((id) => current.find((a) => a.id === id));
    store.save();
    res.json(store.data.announcements);
  });

  admin.patch('/announcements/:id', (req, res) => {
    const a = store.data.announcements.find((x) => x.id === req.params.id);
    if (!a) return res.status(404).json({ error: 'Not found' });
    if ('enabled' in req.body) a.enabled = !!req.body.enabled;
    if (typeof req.body.name === 'string') a.name = req.body.name.trim().slice(0, 80);
    store.save();
    res.json(a);
  });

  admin.delete('/announcements/:id', (req, res) => {
    const idx = store.data.announcements.findIndex((x) => x.id === req.params.id);
    if (idx < 0) return res.status(404).json({ error: 'Not found' });
    const [removed] = store.data.announcements.splice(idx, 1);
    store.save();
    store.removeMediaIfUnused(removed.file);
    res.json({ ok: true });
  });

  admin.patch('/devices/:id', (req, res) => {
    const d = store.data.devices[req.params.id];
    if (!d) return res.status(404).json({ error: 'Not found' });
    if ('signageOnly' in req.body) d.signageOnly = !!req.body.signageOnly;
    if (typeof req.body.name === 'string' && req.body.name.trim()) {
      d.name = req.body.name.trim().slice(0, 60);
      d.nameLocked = true;
    }
    store.save();
    res.json(d);
  });

  admin.delete('/devices/:id', (req, res) => {
    delete store.data.devices[req.params.id];
    store.save();
    res.json({ ok: true });
  });

  app.use('/api/admin', admin);
  app.use(express.static(path.join(here, 'public'), { index: 'admin.html' }));

  // eslint-disable-next-line no-unused-vars
  app.use((err, _req, res, _next) => {
    if (err instanceof ValidationError) return res.status(400).json({ error: err.message });
    if (err instanceof multer.MulterError) return res.status(400).json({ error: err.message });
    if (err.status === 404 || err.statusCode === 404) return res.status(404).json({ error: 'Not found' });
    console.error(err);
    res.status(500).json({ error: 'Server error' });
  });

  return app;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const port = Number(process.env.PORT || 8080);
  if (!process.env.ADMIN_PASSWORD) {
    console.warn('ADMIN_PASSWORD is not set: the admin page will refuse every login.');
  }
  const app = createApp({
    dataDir: process.env.DATA_DIR || '/data',
    adminPassword: process.env.ADMIN_PASSWORD,
    sessionSecret: process.env.SESSION_SECRET,
    deviceKey: process.env.KIOSK_KEY,
    secureCookies: process.env.NODE_ENV === 'production',
  });
  app.listen(port, () => console.log(`CBC kiosk server on :${port}`));
}
