const DAYS = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];
const $ = (sel, root = document) => root.querySelector(sel);

let state = null;

// ---------- helpers ----------
async function api(path, { method = 'GET', body, form } = {}) {
  const res = await fetch(`/api/admin${path}`, {
    method,
    headers: form ? undefined : body ? { 'Content-Type': 'application/json' } : undefined,
    body: form ?? (body ? JSON.stringify(body) : undefined),
    credentials: 'same-origin',
  });
  const data = await res.json().catch(() => ({}));
  if (res.status === 401 && path !== '/login') {
    showLogin();
    throw new Error('Please sign in again');
  }
  if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`);
  return data;
}

let toastTimer;
function toast(msg, bad = false) {
  const t = $('#toast');
  t.textContent = msg;
  t.classList.toggle('bad', bad);
  t.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove('show'), 2600);
}

async function run(fn, okMsg) {
  try {
    await fn();
    if (okMsg) toast(okMsg);
  } catch (e) {
    toast(e.message, true);
  }
}

function el(tag, props = {}, ...children) {
  const n = document.createElement(tag);
  Object.assign(n, props);
  for (const c of children) n.append(c);
  return n;
}

function ago(iso) {
  if (!iso) return 'never';
  const s = Math.round((Date.now() - new Date(iso)) / 1000);
  if (s < 60) return `${s}s ago`;
  if (s < 3600) return `${Math.round(s / 60)} min ago`;
  if (s < 86400) return `${Math.round(s / 3600)} h ago`;
  return new Date(iso).toLocaleDateString();
}

// ---------- auth ----------
function showLogin() {
  $('#app').hidden = true;
  $('#login').hidden = false;
}

$('#login-form').addEventListener('submit', async (e) => {
  e.preventDefault();
  $('#login-error').textContent = '';
  try {
    await api('/login', { method: 'POST', body: { password: e.target.password.value } });
    e.target.reset();
    await load();
  } catch (err) {
    $('#login-error').textContent = err.message;
  }
});

$('#logout').addEventListener('click', () => run(async () => {
  await api('/logout', { method: 'POST' });
  showLogin();
}));

// ---------- tabs ----------
for (const b of document.querySelectorAll('[data-tab]')) {
  b.addEventListener('click', () => {
    for (const o of document.querySelectorAll('[data-tab]')) o.setAttribute('aria-selected', o === b);
    for (const s of document.querySelectorAll('.tab')) s.hidden = s.id !== `tab-${b.dataset.tab}`;
    if (b.dataset.tab === 'tvs') refreshState();
  });
}

// ---------- announcements ----------
function renderAnnouncements() {
  const list = $('#ann-list');
  list.replaceChildren();
  const anns = state.announcements;
  $('#ann-empty').hidden = anns.length > 0;
  let n = 0;
  anns.forEach((a, i) => {
    const toggle = el('input', { type: 'checkbox', checked: a.enabled });
    toggle.addEventListener('change', () => run(async () => {
      Object.assign(a, await api(`/announcements/${a.id}`, { method: 'PATCH', body: { enabled: toggle.checked } }));
      renderAnnouncements();
    }, toggle.checked ? 'Showing on TVs' : 'Hidden from TVs'));

    const move = (dir) => run(async () => {
      const ids = anns.map((x) => x.id);
      const j = i + dir;
      if (j < 0 || j >= ids.length) return;
      [ids[i], ids[j]] = [ids[j], ids[i]];
      state.announcements = await api('/announcements/order', { method: 'PUT', body: { ids } });
      renderAnnouncements();
    });
    const up = el('button', { className: 'ghost icon', title: 'Move earlier', textContent: '←', disabled: i === 0 });
    const down = el('button', { className: 'ghost icon', title: 'Move later', textContent: '→', disabled: i === anns.length - 1 });
    up.onclick = () => move(-1);
    down.onclick = () => move(1);

    const del = el('button', { className: 'ghost icon danger', title: 'Delete', textContent: '✕' });
    del.onclick = () => {
      if (!confirm(`Delete "${a.name}"?`)) return;
      run(async () => {
        await api(`/announcements/${a.id}`, { method: 'DELETE' });
        state.announcements = anns.filter((x) => x.id !== a.id);
        renderAnnouncements();
      }, 'Deleted');
    };

    const li = el('li', { className: `ann${a.enabled ? '' : ' off'}` },
      el('img', { src: `/media/${a.file}`, alt: a.name, loading: 'lazy' }),
      el('div', { className: 'meta' },
        el('span', { className: 'num', textContent: a.enabled ? String(++n) : '–' }),
        el('span', { className: 'name', textContent: a.name, title: a.name }),
        up, down,
        el('label', { className: 'switch', title: 'Show on TVs' }, toggle),
        del,
      ),
    );
    list.append(li);
  });
}

async function uploadAnnouncements(files) {
  if (!files.length) return;
  const form = new FormData();
  for (const f of files) form.append('files', f);
  await run(async () => {
    const res = await api('/announcements', { method: 'POST', form });
    state.announcements = res.announcements;
    renderAnnouncements();
    if (res.rejected.length) toast(`Skipped (not JPG/PNG/WebP): ${res.rejected.join(', ')}`, true);
    else toast(`Uploaded ${files.length} slide${files.length > 1 ? 's' : ''}`);
  });
}

$('#ann-upload').addEventListener('change', (e) => {
  uploadAnnouncements([...e.target.files]);
  e.target.value = '';
});
const drop = $('#ann-drop');
drop.addEventListener('dragover', (e) => { e.preventDefault(); drop.classList.add('over'); });
drop.addEventListener('dragleave', () => drop.classList.remove('over'));
drop.addEventListener('drop', (e) => {
  e.preventDefault();
  drop.classList.remove('over');
  uploadAnnouncements([...e.dataTransfer.files]);
});

// ---------- signage ----------
function addItemRow(item = { label: '', location: '' }) {
  const row = $('#item-row').content.firstElementChild.cloneNode(true);
  $('.item-label', row).value = item.label;
  $('.item-location', row).value = item.location;
  $('.remove', row).onclick = () => { row.remove(); renderPreview(); };
  $('.up', row).onclick = () => { row.previousElementSibling?.before(row); renderPreview(); };
  $('.down', row).onclick = () => { row.nextElementSibling?.after(row); renderPreview(); };
  row.addEventListener('input', renderPreview);
  $('#items').append(row);
}

function readSignageForm() {
  const f = $('#signage-form');
  return {
    title: f.title.value,
    subtitle: f.subtitle.value,
    textColor: f.textColor.value.toUpperCase(),
    accentColor: f.accentColor.value.toUpperCase(),
    panelOpacity: Number(f.panelOpacity.value),
    items: [...document.querySelectorAll('#items .item-row')].map((r) => ({
      label: $('.item-label', r).value,
      location: $('.item-location', r).value,
    })),
  };
}

function fillSignageForm() {
  const s = state.signage;
  const f = $('#signage-form');
  f.title.value = s.title;
  f.subtitle.value = s.subtitle;
  f.textColor.value = s.textColor.toLowerCase();
  f.accentColor.value = s.accentColor.toLowerCase();
  f.panelOpacity.value = s.panelOpacity;
  $('#items').replaceChildren();
  s.items.forEach(addItemRow);
  $('#bg-remove').hidden = !s.background;
  renderPreview();
}

function renderPreview() {
  const s = readSignageForm();
  const p = $('#preview');
  p.style.backgroundImage = state.signage.background ? `url(/media/${state.signage.background})` : '';
  const panel = $('.sg-panel', p);
  panel.style.background = `rgba(0,0,0,${s.panelOpacity})`;
  panel.style.color = s.textColor;
  $('.sg-subtitle', p).textContent = s.subtitle;
  $('.sg-subtitle', p).style.color = s.accentColor;
  $('.sg-title', p).textContent = s.title;
  const items = s.items.filter((i) => i.label || i.location);
  // Same shrink rule as the TV app: more rooms -> smaller text.
  p.style.setProperty('--item-size', `${Math.min(2.9, 22 / Math.max(items.length, 1))}cqw`);
  $('.sg-items', p).replaceChildren(...items.map((i) => {
    const dot = el('span', { className: 'dot' });
    dot.style.background = s.accentColor;
    return el('div', { className: 'sg-item' }, dot,
      el('span', { className: 'label', textContent: i.label }),
      el('span', { className: 'loc', textContent: i.location }));
  }));
}

$('#signage-form').addEventListener('input', renderPreview);
$('#add-item').onclick = () => { addItemRow(); renderPreview(); };
$('#signage-form').addEventListener('submit', (e) => {
  e.preventDefault();
  run(async () => {
    state.signage = await api('/signage', { method: 'PUT', body: readSignageForm() });
    fillSignageForm();
  }, 'Signage saved. TVs update within a couple of minutes.');
});
$('#bg-upload').addEventListener('change', (e) => {
  const file = e.target.files[0];
  e.target.value = '';
  if (!file) return;
  const form = new FormData();
  form.append('file', file);
  run(async () => {
    const pending = readSignageForm();
    const saved = await api('/signage/background', { method: 'POST', form });
    // Keep any unsaved text edits in the form; only the background came from the server.
    state.signage = { ...saved, ...pending };
    fillSignageForm();
  }, 'Template uploaded');
});
$('#bg-remove').onclick = () => run(async () => {
  state.signage = await api('/signage/background', { method: 'DELETE' });
  fillSignageForm();
}, 'Template removed');

// ---------- schedule ----------
function addWindowRow(w = { days: ['SUN'], start: '10:00', end: '11:15' }) {
  const row = $('#window-row').content.firstElementChild.cloneNode(true);
  const days = $('.days', row);
  for (const d of DAYS) {
    days.append(el('label', {}, el('input', { type: 'checkbox', value: d, checked: w.days.includes(d) }), d[0] + d.slice(1).toLowerCase()));
  }
  $('.start', row).value = w.start;
  $('.end', row).value = w.end;
  $('.remove', row).onclick = () => row.remove();
  $('#windows').append(row);
}

function fillSettingsForm() {
  const s = state.settings;
  const f = $('#settings-form');
  f.streamUrl.value = s.streamUrl;
  f.signageSeconds.value = s.signageSeconds;
  f.announcementSeconds.value = s.announcementSeconds;
  f.timezone.value = s.timezone;
  f.refreshSeconds.value = s.refreshSeconds;
  $('#windows').replaceChildren();
  s.schedule.forEach(addWindowRow);
}

$('#add-window').onclick = () => addWindowRow();
$('#settings-form').addEventListener('submit', (e) => {
  e.preventDefault();
  const f = e.target;
  run(async () => {
    state.settings = await api('/settings', {
      method: 'PUT',
      body: {
        streamUrl: f.streamUrl.value,
        signageSeconds: Number(f.signageSeconds.value),
        announcementSeconds: Number(f.announcementSeconds.value),
        timezone: f.timezone.value,
        refreshSeconds: Number(f.refreshSeconds.value),
        schedule: [...document.querySelectorAll('#windows .window-row')].map((r) => ({
          days: [...r.querySelectorAll('.days input:checked')].map((c) => c.value),
          start: $('.start', r).value,
          end: $('.end', r).value,
        })),
      },
    });
    fillSettingsForm();
  }, 'Saved. TVs pick this up on their next check-in.');
});

// ---------- TVs ----------
function renderTvs() {
  const rows = $('#tv-rows');
  rows.replaceChildren();
  const entries = Object.entries(state.devices).sort((a, b) => a[1].name.localeCompare(b[1].name));
  $('#tv-empty').hidden = entries.length > 0;
  const staleMs = state.settings.refreshSeconds * 3 * 1000;
  for (const [id, d] of entries) {
    const stale = Date.now() - new Date(d.lastSeen) > staleMs;
    const name = el('input', { value: d.name, title: `Device ${id}` });
    name.addEventListener('change', () => run(async () => {
      state.devices[id] = await api(`/devices/${encodeURIComponent(id)}`, { method: 'PATCH', body: { name: name.value } });
    }, 'Renamed'));
    const only = el('input', { type: 'checkbox', checked: !!d.signageOnly });
    only.addEventListener('change', () => run(async () => {
      state.devices[id] = await api(`/devices/${encodeURIComponent(id)}`, { method: 'PATCH', body: { signageOnly: only.checked } });
    }, only.checked ? 'This TV stays on signage' : 'This TV will show the service'));
    const forget = el('button', { className: 'ghost icon danger', title: 'Forget this TV', textContent: '✕' });
    forget.onclick = () => {
      if (!confirm(`Forget "${d.name}"? It will reappear the next time it checks in.`)) return;
      run(async () => {
        await api(`/devices/${encodeURIComponent(id)}`, { method: 'DELETE' });
        delete state.devices[id];
        renderTvs();
      });
    };
    const mode = el('span', { className: `pill${d.mode === 'stream' ? ' live' : ''}${stale ? ' stale' : ''}`, textContent: stale ? 'offline' : d.mode || '?' });
    rows.append(el('tr', {},
      el('td', {}, name),
      el('td', {}, mode),
      el('td', { textContent: ago(d.lastSeen) }),
      el('td', { textContent: d.manifestVersion === state.manifestVersion ? 'Yes' : 'Updating…' }),
      el('td', {}, only),
      el('td', {}, forget),
    ));
  }
}
$('#refresh-tvs').onclick = () => refreshState();

// ---------- boot ----------
async function refreshState() {
  await run(async () => {
    state = await api('/state');
    renderTvs();
  });
}

async function load() {
  state = await api('/state');
  $('#login').hidden = true;
  $('#app').hidden = false;
  renderAnnouncements();
  fillSignageForm();
  fillSettingsForm();
  renderTvs();
}

load().catch(() => showLogin());
