// Tiny JSON-file store. The church has a handful of TVs and a few dozen
// slides, so a single file on the Fly volume is plenty and has no native deps.
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

export const DAYS = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];

export function defaultData() {
  return {
    settings: {
      streamUrl: 'http://192.168.8.164:8090/cbc.ts',
      // Church is in Alabama. Empty would mean "use each TV's own setting".
      timezone: 'America/Chicago',
      signageSeconds: 25,
      announcementSeconds: 6.5,
      refreshSeconds: 120,
      // Sunday service: flip to the live stream 10:00-11:15.
      schedule: [{ days: ['SUN'], start: '10:00', end: '11:15' }],
    },
    signage: {
      background: null,
      title: 'Welcome to Cinema Baptist Church',
      subtitle: 'Sunday School',
      items: [
        { label: "Men's Sunday School", location: '2nd Floor' },
        { label: "Women's Sunday School", location: '2nd Floor' },
        { label: 'Children', location: 'Kids Wing' },
      ],
      textColor: '#FFFFFF',
      accentColor: '#F2B134',
      panelOpacity: 0.55,
    },
    announcements: [],
    devices: {},
  };
}

export class Store {
  constructor(dataDir) {
    this.dataDir = dataDir;
    this.mediaDir = path.join(dataDir, 'media');
    this.file = path.join(dataDir, 'db.json');
    fs.mkdirSync(this.mediaDir, { recursive: true });
    this.data = this.#load();
  }

  #load() {
    const base = defaultData();
    if (!fs.existsSync(this.file)) return base;
    try {
      const saved = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      return {
        settings: { ...base.settings, ...saved.settings },
        signage: { ...base.signage, ...saved.signage },
        announcements: Array.isArray(saved.announcements) ? saved.announcements : [],
        devices: saved.devices && typeof saved.devices === 'object' ? saved.devices : {},
      };
    } catch (err) {
      console.error('db.json unreadable, starting from defaults:', err.message);
      return base;
    }
  }

  save() {
    // Write-then-rename so a crash mid-write never corrupts the file.
    const tmp = `${this.file}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2));
    fs.renameSync(tmp, this.file);
  }

  /** Store an uploaded file under a content-hash name, so TVs can cache by name forever. */
  saveMedia(buffer, ext) {
    const hash = crypto.createHash('sha256').update(buffer).digest('hex').slice(0, 24);
    const name = `${hash}${ext}`;
    const dest = path.join(this.mediaDir, name);
    if (!fs.existsSync(dest)) fs.writeFileSync(dest, buffer);
    return name;
  }

  removeMediaIfUnused(name) {
    if (!name) return;
    const used =
      this.data.signage.background === name ||
      this.data.announcements.some((a) => a.file === name);
    if (!used) fs.rmSync(path.join(this.mediaDir, name), { force: true });
  }

  /** What the TVs download. `version` changes whenever any content changes. */
  manifest() {
    const { settings, signage, announcements, devices } = this.data;
    const body = {
      settings,
      signage: {
        ...signage,
        background: signage.background ? `/media/${signage.background}` : null,
      },
      announcements: announcements
        .filter((a) => a.enabled)
        .map((a) => ({ id: a.id, url: `/media/${a.file}` })),
      // Per-TV overrides, keyed by device id (e.g. TVs that should never show the stream).
      devices: Object.fromEntries(
        Object.entries(devices).map(([id, d]) => [id, { signageOnly: !!d.signageOnly }]),
      ),
    };
    const version = crypto.createHash('sha1').update(JSON.stringify(body)).digest('hex').slice(0, 12);
    return { version, ...body };
  }
}
