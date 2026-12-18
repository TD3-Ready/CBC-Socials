import { DAYS } from './store.js';

const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;
const COLOR = /^#[0-9a-fA-F]{6}$/;

export class ValidationError extends Error {}

function num(value, name, min, max) {
  const n = Number(value);
  if (!Number.isFinite(n) || n < min || n > max) {
    throw new ValidationError(`${name} must be a number between ${min} and ${max}`);
  }
  return n;
}

function str(value, name, max = 200) {
  if (typeof value !== 'string') throw new ValidationError(`${name} must be text`);
  const s = value.trim();
  if (s.length > max) throw new ValidationError(`${name} is too long (max ${max} characters)`);
  return s;
}

export function validateSettings(input, current) {
  const out = { ...current };
  if ('streamUrl' in input) {
    const url = str(input.streamUrl, 'Stream URL', 500);
    if (!/^(https?|rtsp|rtmp|udp|rtp):\/\//i.test(url)) {
      throw new ValidationError('Stream URL must start with http://, https://, rtsp://, rtmp://, udp:// or rtp://');
    }
    out.streamUrl = url;
  }
  if ('timezone' in input) {
    const tz = str(input.timezone, 'Time zone', 64);
    if (tz) {
      try {
        new Intl.DateTimeFormat('en-US', { timeZone: tz });
      } catch {
        throw new ValidationError(`Unknown time zone "${tz}" (example: America/Chicago)`);
      }
    }
    out.timezone = tz;
  }
  if ('signageSeconds' in input) out.signageSeconds = num(input.signageSeconds, 'Signage seconds', 3, 600);
  if ('announcementSeconds' in input) out.announcementSeconds = num(input.announcementSeconds, 'Announcement seconds', 2, 120);
  if ('refreshSeconds' in input) out.refreshSeconds = num(input.refreshSeconds, 'Refresh seconds', 30, 3600);
  if ('schedule' in input) {
    if (!Array.isArray(input.schedule) || input.schedule.length > 20) {
      throw new ValidationError('Schedule must be a list of up to 20 windows');
    }
    out.schedule = input.schedule.map((w, i) => {
      const label = `Schedule window ${i + 1}`;
      if (!Array.isArray(w.days) || w.days.length === 0 || !w.days.every((d) => DAYS.includes(d))) {
        throw new ValidationError(`${label}: pick at least one day`);
      }
      if (!TIME.test(w.start) || !TIME.test(w.end)) {
        throw new ValidationError(`${label}: times must look like 10:00`);
      }
      if (w.end <= w.start) throw new ValidationError(`${label}: end time must be after start time`);
      return { days: DAYS.filter((d) => w.days.includes(d)), start: w.start, end: w.end };
    });
  }
  return out;
}

export function validateSignage(input, current) {
  const out = { ...current };
  if ('title' in input) out.title = str(input.title, 'Title', 120);
  if ('subtitle' in input) out.subtitle = str(input.subtitle, 'Subtitle', 120);
  if ('textColor' in input) {
    if (!COLOR.test(input.textColor)) throw new ValidationError('Text color must look like #FFFFFF');
    out.textColor = input.textColor;
  }
  if ('accentColor' in input) {
    if (!COLOR.test(input.accentColor)) throw new ValidationError('Accent color must look like #F2B134');
    out.accentColor = input.accentColor;
  }
  if ('panelOpacity' in input) out.panelOpacity = num(input.panelOpacity, 'Panel darkness', 0, 1);
  if ('items' in input) {
    if (!Array.isArray(input.items) || input.items.length > 16) {
      throw new ValidationError('Signage can list up to 16 rooms');
    }
    out.items = input.items
      .map((it, i) => ({
        label: str(it.label ?? '', `Row ${i + 1} name`, 80),
        location: str(it.location ?? '', `Row ${i + 1} location`, 80),
      }))
      .filter((it) => it.label || it.location);
  }
  return out;
}
