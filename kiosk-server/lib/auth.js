import crypto from 'node:crypto';

const COOKIE = 'cbc_admin';
const SESSION_HOURS = 24 * 14;

function sign(secret, value) {
  return crypto.createHmac('sha256', secret).update(value).digest('base64url');
}

function safeEqual(a, b) {
  const ba = Buffer.from(String(a));
  const bb = Buffer.from(String(b));
  return ba.length === bb.length && crypto.timingSafeEqual(ba, bb);
}

function readCookie(req, name) {
  const header = req.headers.cookie || '';
  for (const part of header.split(';')) {
    const [k, ...v] = part.trim().split('=');
    if (k === name) return decodeURIComponent(v.join('='));
  }
  return null;
}

export function createAuth({ adminPassword, sessionSecret, deviceKey, secureCookies }) {
  const secret = sessionSecret || crypto.randomBytes(32).toString('hex');
  const failures = new Map(); // ip -> { count, until }

  function isAdmin(req) {
    const token = readCookie(req, COOKIE);
    if (!token) return false;
    const [expires, mac] = token.split('.');
    if (!expires || !mac || Number(expires) < Date.now()) return false;
    return safeEqual(mac, sign(secret, `admin:${expires}`));
  }

  function isDevice(req) {
    if (!deviceKey) return true; // feed is open unless a key is configured
    const key = req.get('x-kiosk-key') || req.query.key;
    return !!key && safeEqual(key, deviceKey);
  }

  return {
    isAdmin,

    login(req, res) {
      const ip = req.ip;
      const f = failures.get(ip);
      if (f && f.until > Date.now()) {
        return res.status(429).json({ error: 'Too many attempts. Wait a minute and try again.' });
      }
      if (!adminPassword || !safeEqual(req.body?.password ?? '', adminPassword)) {
        const count = (f?.count ?? 0) + 1;
        failures.set(ip, { count, until: count >= 5 ? Date.now() + 60_000 : 0 });
        return res.status(401).json({ error: 'Wrong password' });
      }
      failures.delete(ip);
      const expires = Date.now() + SESSION_HOURS * 3600_000;
      const token = `${expires}.${sign(secret, `admin:${expires}`)}`;
      res.setHeader(
        'Set-Cookie',
        `${COOKIE}=${token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=${SESSION_HOURS * 3600}${secureCookies ? '; Secure' : ''}`,
      );
      res.json({ ok: true });
    },

    logout(_req, res) {
      res.setHeader('Set-Cookie', `${COOKIE}=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0`);
      res.json({ ok: true });
    },

    requireAdmin(req, res, next) {
      if (isAdmin(req)) return next();
      res.status(401).json({ error: 'Please log in' });
    },

    /** TVs use the device key; a logged-in admin can also read (for previews). */
    requireDeviceOrAdmin(req, res, next) {
      if (isDevice(req) || isAdmin(req)) return next();
      res.status(401).json({ error: 'Missing or wrong kiosk key' });
    },
  };
}
