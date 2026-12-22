// Garage – Weboberfläche. Liest den Bestand über /api/web/state; Verbrauch und Erinnerungen rechnet der
// Server mit demselben Code wie die App. Alle Texte aus den Daten laufen über esc().
'use strict';

const CATS = [
  ['uebersicht', 'Übersicht'],
  ['steckbrief', 'Steckbrief'],
  ['betankungen', 'Betankungen'],
  ['service', 'Service'],
  ['reifen', 'Reifen'],
  ['fahrtenbuch', 'Fahrtenbuch'],
  ['kosten', 'Kosten'],
  ['dokumente', 'Dokumente'],
];
const GLOBAL = [
  ['auswertung', 'Auswertung', 'M4 20V10M10 20V4M16 20v-7M22 20H2'],
  ['import', 'Import', 'M12 3v12m0 0l-4-4m4 4l4-4M4 21h16'],
  ['einstellungen', 'Einstellungen', 'M12 15a3 3 0 100-6 3 3 0 000 6zM19.4 15a1.7 1.7 0 00.3 1.8l.1.1a2 2 0 11-2.8 2.8l-.1-.1a1.7 1.7 0 00-1.8-.3 1.7 1.7 0 00-1 1.5V21a2 2 0 11-4 0v-.1a1.7 1.7 0 00-1.1-1.5 1.7 1.7 0 00-1.8.3l-.1.1a2 2 0 11-2.8-2.8l.1-.1a1.7 1.7 0 00.3-1.8 1.7 1.7 0 00-1.5-1H3a2 2 0 110-4h.1a1.7 1.7 0 001.5-1.1 1.7 1.7 0 00-.3-1.8l-.1-.1a2 2 0 112.8-2.8l.1.1a1.7 1.7 0 001.8.3H9a1.7 1.7 0 001-1.5V3a2 2 0 114 0v.1a1.7 1.7 0 001 1.5 1.7 1.7 0 001.8-.3l.1-.1a2 2 0 112.8 2.8l-.1.1a1.7 1.7 0 00-.3 1.8V9a1.7 1.7 0 001.5 1H21a2 2 0 110 4h-.1a1.7 1.7 0 00-1.5 1z'],
];
const ICON = {
  car: 'M5 17h14M6 17v2M18 17v2M3 13l2-6h14l2 6v4H3z M7 13h.01M17 13h.01',
  bike: 'M5 18a3 3 0 100-6 3 3 0 000 6zM19 18a3 3 0 100-6 3 3 0 000 6zM5 15l4-6h5l3 6M12 9l2-3h3',
  chev: 'M6 9l6 6 6-6',
  sync: 'M20 11a8 8 0 00-14.3-3.9L3 10m0-6v6h6M4 13a8 8 0 0014.3 3.9L21 14m0 6v-6h-6',
  check: 'M12 2a10 10 0 100 20 10 10 0 000-20zM8 12.5l2.7 2.7L16 9.5',
  warn: 'M12 3L2 20h20zM12 10v4M12 17h.01',
  folder: 'M3 7a2 2 0 012-2h4l2 2h8a2 2 0 012 2v8a2 2 0 01-2 2H5a2 2 0 01-2-2z',
  back: 'M19 12H5m6-6l-6 6 6 6',
};
/** Symbole der Abschnitte im Steckbrief (Arten wie in der App). */
const SPEC_ICON = {
  tire: 'M12 3a9 9 0 100 18 9 9 0 000-18zM12 8a4 4 0 100 8 4 4 0 000-8zM12 3v5M12 16v5M3 12h5M16 12h5',
  fluid: 'M12 3s6 6.5 6 11a6 6 0 01-12 0c0-4.5 6-11 6-11z',
  brake: 'M12 4a8 8 0 100 16 8 8 0 000-16zM12 9a3 3 0 100 6 3 3 0 000-6zM2.5 7a11 11 0 000 10M21.5 7a11 11 0 010 10',
  electric: 'M13 2L5 14h6l-1 8 8-12h-6z',
  light: 'M9 18h6M10 21h4M8.5 15a6 6 0 117 0V18h-7z',
  air: 'M3 8h11a2.5 2.5 0 10-2.5-2.5M3 12h16a2.5 2.5 0 11-2.5 2.5M3 16h8a2.5 2.5 0 11-2.5 2.5',
  measure: 'M3 8h18v8H3zM7 8v3M11 8v4M15 8v3M19 8v4',
  doc: 'M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6',
  engine: 'M12 9a3 3 0 100 6 3 3 0 000-6zM12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.2 2.2M16.2 16.2l2.2 2.2M18.4 5.6l-2.2 2.2M7.8 16.2l-2.2 2.2',
  tool: 'M14.5 6a4 4 0 005 5L10 20.5a2 2 0 01-3-3L16.5 8M14.5 6a4 4 0 015-3l-2.5 3 1.5 1.5 3-2.5',
  other: 'M4 6h16M4 12h16M4 18h10',
};
const svg = (d, size = 18) =>
  `<svg width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${d}"/></svg>`;

let S = null;            // Stand vom Server
let route = { v: null, view: 'uebersicht' };
const sorts = {};        // Sortierung je Tabelle

// ---------------- Hilfen ----------------
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const nf = (x, d = 0) => x == null || isNaN(x) ? '–' : Number(x).toLocaleString('de-DE', { minimumFractionDigits: d, maximumFractionDigits: d });
const date = ms => ms ? new Date(ms).toLocaleDateString('de-DE', { day: '2-digit', month: '2-digit', year: 'numeric' }) : '–';
const dateTime = ms => ms ? new Date(ms).toLocaleString('de-DE', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit' }) : '–';
const money = (x, v) => x == null ? '–' : nf(x, 2) + ' ' + esc(v?.currency || '€');
const dist = v => v?.distanceUnit || 'km';
const amountUnit = (v, fuel) => fuel === 'Strom' ? 'kWh' : fuel === 'CNG' ? 'kg' : (v?.volumeUnit?.startsWith('gal') ? 'gal' : 'l');
function consumption(v, fuel, per100) {
  if (per100 == null || per100 <= 0) return '–';
  const a = amountUnit(v, fuel), d = dist(v);
  if (v?.consumptionFormat === 'perUnit') return nf(100 / per100, 1) + ' ' + (d === 'mi' && a === 'gal' ? 'mpg' : `${d}/${a}`);
  return nf(per100, 2) + ` ${a}/100 ${d}`;
}
const live = list => (list || []).filter(x => !x.deleted);
const vehicles = () => live(S.data.vehicles).sort((a, b) => Number(a.archived) - Number(b.archived) || a.name.localeCompare(b.name, 'de'));
const vehicle = id => S.data.vehicles.find(v => v.id === id);
const of = (list, vid) => live(list).filter(x => x.vehicleId === vid);
const fileUrl = (dir, name) => `/api/web/files/${dir}/${encodeURIComponent(name)}`;
const photos = v => S.photosOf[v.id] || [];
/** Vorschau einer Belegdatei: Fotos selbst, bei PDFs die erste Seite vom Server, sonst der Dateityp. */
function fileThumb(name) {
  const ext = name.split('.').pop().toLowerCase();
  if (['jpg', 'jpeg', 'png', 'webp'].includes(ext)) return `<img src="${fileUrl('attachments', name)}" alt="" loading="lazy">`;
  if (ext === 'pdf') return `<img src="/api/web/preview/${encodeURIComponent(name)}" alt="" loading="lazy" data-instead="PDF">`;
  return esc(ext.toUpperCase());
}
/** Lässt sich ein PDF nicht darstellen, steht statt des Bildes der Dateityp da. */
function bindThumbs() {
  document.querySelectorAll('[data-instead]').forEach(i => i.addEventListener('error', () => i.replaceWith(i.dataset.instead)));
}
const receipts = names => (names || '').split('|').filter(n => n && S.attachments.includes(n));
/** Spalte mit den Belegen eines Eintrags, klein und zum Öffnen. */
const receiptColumn = ['Belege', x => receipts(x.attachments).length, x => `<div class="receipts">${receipts(x.attachments).map((n, i) =>
  `<a class="receipt" href="${fileUrl('attachments', n)}" target="_blank" rel="noopener" title="Beleg ${i + 1} öffnen" aria-label="Beleg ${i + 1} öffnen">${fileThumb(n)}</a>`).join('')}</div>`];

/** Google-Polyline (wie in der App, 1e5) → [[lat, lon], …] */
function decodePolyline(s) {
  const out = []; let i = 0, lat = 0, lon = 0;
  const next = () => { let r = 0, sh = 0, b; do { b = s.charCodeAt(i++) - 63; r |= (b & 0x1f) << sh; sh += 5; } while (b >= 0x20); return r & 1 ? ~(r >> 1) : r >> 1; };
  while (i < s.length) { lat += next(); lon += next(); out.push([lat / 1e5, lon / 1e5]); }
  return out;
}

const store = {
  get(k, d) { try { return JSON.parse(localStorage.getItem('garage.' + k)) ?? d; } catch { return d; } },
  set(k, v) { try { localStorage.setItem('garage.' + k, JSON.stringify(v)); } catch { /* privat */ } },
};

async function api(path, opts = {}) {
  const r = await fetch(path, { credentials: 'same-origin', headers: { 'Content-Type': 'application/json' }, ...opts });
  if (r.status === 401 || r.redirected) { location.href = '/login'; throw new Error('abgemeldet'); }
  const text = await r.text();
  const body = text ? (() => { try { return JSON.parse(text); } catch { return { message: text }; } })() : {};
  if (!r.ok) throw new Error(body.message || ('Fehler ' + r.status));
  return body;
}

const post = (path, body) => api(path, { method: 'POST', body: body && JSON.stringify(body) });

// ---------------- Navigation ----------------
function parseHash() {
  const p = location.hash.replace(/^#\/?/, '').split('/');
  if (p[0] === 'v' && p[1]) route = { v: decodeURIComponent(p[1]), view: p[2] || 'uebersicht' };
  else if (GLOBAL.some(g => g[0] === p[0])) route = { v: null, view: p[0] };
  else {
    const first = vehicles()[0];
    route = first ? { v: first.id, view: 'uebersicht' } : { v: null, view: 'einstellungen' };
  }
}
const href = (v, view) => v ? `#/v/${encodeURIComponent(v)}/${view}` : `#/${view}`;

function renderSidebar() {
  const open = new Set(store.get('open', route.v ? [route.v] : []));
  if (route.v) open.add(route.v);
  document.getElementById('vehicles').innerHTML = vehicles().map(v => {
    const exp = open.has(v.id);
    const bike = v.vehicleType === 'Motorrad';
    const photo = photos(v)[0];
    const thumb = photo ? `<img class="thumb" src="${fileUrl('photos', photo.name)}" alt="">` : `<span class="thumb">${svg(bike ? ICON.bike : ICON.car)}</span>`;
    return `<button class="veh${route.v === v.id ? ' on' : ''}" aria-expanded="${exp}" data-veh="${esc(v.id)}">
        <span class="chev">${svg(ICON.chev, 14)}</span>${thumb}
        <span>${esc(v.name || 'Fahrzeug')}</span>${v.archived ? '<span class="pill">archiviert</span>' : ''}</button>
      <div class="cats" ${exp ? '' : 'hidden'}>${CATS.map(([k, t]) =>
        `<a class="cat${route.v === v.id && route.view === k ? ' on' : ''}" href="${href(v.id, k)}">${t}</a>`).join('')}</div>`;
  }).join('') || '<p class="muted" style="padding:0 8px">Noch keine Fahrzeuge.</p>';
  document.getElementById('navBottom').innerHTML = GLOBAL.map(([k, t, ic]) =>
    `<a class="cat${!route.v && route.view === k ? ' on' : ''}" href="${href(null, k)}">${svg(ic, 16)} ${t}</a>`).join('') +
    `<div class="who"><span>${esc(S.user)}</span><form method="post" action="/logout"><button class="link">Abmelden</button></form></div>`;
  document.querySelectorAll('.veh').forEach(b => b.addEventListener('click', () => {
    const id = b.dataset.veh, now = b.getAttribute('aria-expanded') !== 'true';
    b.setAttribute('aria-expanded', String(now));
    b.nextElementSibling.hidden = !now;
    const set = new Set(store.get('open', []));
    now ? set.add(id) : set.delete(id);
    store.set('open', [...set]);
  }));
}

// ---------------- Tabellen ----------------
/** cols: [Titel, Wert(x) für Sortierung, Anzeige(x) als HTML, 'num'?]; edit: Art der Einträge (Zeile anklickbar) */
function table(key, rows, cols, defaultSort, edit) {
  if (!rows.length) return '<div class="table-wrap"><div class="empty">Keine Einträge.</div></div>';
  const s = sorts[key] || defaultSort || { i: 0, dir: -1 };
  const sorted = [...rows].sort((a, b) => {
    const x = cols[s.i][1](a), y = cols[s.i][1](b);
    return (x > y ? 1 : x < y ? -1 : 0) * s.dir;
  });
  const head = cols.map((c, i) => `<th data-t="${key}" data-i="${i}" class="${c[3] || ''}" ${i === s.i ? `aria-sort="${s.dir > 0 ? 'ascending' : 'descending'}"` : ''}>${c[0]}${i === s.i ? ` <span class="arrow">${s.dir > 0 ? '▲' : '▼'}</span>` : ''}</th>`).join('');
  const body = sorted.map(r => (edit ? `<tr class="editable" data-edit="${edit}" data-id="${esc(r.id)}" tabindex="0">` : '<tr>') +
    cols.map(c => `<td class="${c[3] || ''}">${c[2](r)}</td>`).join('') + '</tr>').join('');
  return `<div class="table-wrap"><table><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table></div>`;
}
function bindSort() {
  document.querySelectorAll('th[data-t]').forEach(th => th.addEventListener('click', () => {
    const k = th.dataset.t, i = Number(th.dataset.i), cur = sorts[k];
    sorts[k] = { i, dir: cur && cur.i === i ? -cur.dir : -1 };
    render();
  }));
}

// ---------------- Ansichten je Fahrzeug ----------------
/** Antippen kopiert den Wert, wie in der App. */
const specRow = (name, value) => `<button type="button" class="spec" data-copy="${esc(value)}" title="Kopieren"><span>${esc(name)}</span><b>${esc(value)}</b></button>`;
const specCard = (title, icon, body) => `<section class="card"><h3><span class="ic">${svg(icon, 20)}</span>${esc(title)}</h3>${body}</section>`;
function viewSpecs(v) {
  const basics = [
    ['Kennzeichen', v.plate], ['Fahrzeugart', v.vehicleType], ['Antrieb', v.driveType], ['Kraftstoff', v.defaultFuelType],
    ['Tankinhalt', v.tankCapacity ? `${nf(v.tankCapacity)} ${amountUnit(v, v.defaultFuelType)}` : ''],
    ['Batterie', v.batteryCapacity ? `${nf(v.batteryCapacity)} kWh` : ''],
    ['Kilometerstand', `${nf(S.summaries[v.id].odometer)} ${dist(v)}`],
  ].filter(f => f[1]).map(f => specRow(...f)).join('');
  const groups = S.summaries[v.id].specs.map(g => specCard(g.title || 'Weitere Angaben', SPEC_ICON[g.kind] || SPEC_ICON.other,
    g.fields.map(f => f.heading ? `<div class="spec-sub">${esc(f.value)}</div>` : specRow(f.name, f.value)).join('') || '<p class="muted">Noch leer.</p>')).join('');
  return `<div class="cards">${specCard('Grunddaten', v.vehicleType === 'Motorrad' ? ICON.bike : ICON.car, basics)}${groups}</div>` +
    (groups ? '' : '<p class="muted">Weitere Angaben tragen Sie in der App unter „Steckbrief“ ein.</p>');
}
function bindSpecs() {
  document.querySelectorAll('[data-copy]').forEach(b => b.addEventListener('click', async () => {
    try { await navigator.clipboard.writeText(b.dataset.copy); } catch { return; }
    const t = b.querySelector('b');
    b.classList.add('done');
    t.textContent = 'Kopiert';
    setTimeout(() => { b.classList.remove('done'); t.textContent = b.dataset.copy; }, 900);
  }));
}

function viewRefuels(v) {
  const per = S.summaries[v.id].stats.perRefuel || {};
  const rows = of(S.data.refuels, v.id);
  const q = (store.get('q.ref', '') || '').toLowerCase();
  const filtered = q ? rows.filter(r => [r.stationBrand, r.stationAddress, r.note, r.fuelType].join(' ').toLowerCase().includes(q)) : rows;
  return `<div class="filter"><input id="q" placeholder="Suchen: Tankstelle, Ort, Notiz …" value="${esc(q)}"></div>` +
    table('ref', filtered, [
      ['Datum', r => r.timestamp, r => date(r.timestamp)],
      [dist(v), r => r.odometer, r => nf(r.odometer), 'num'],
      ['Menge', r => r.amount, r => nf(r.amount, 2) + ' ' + amountUnit(v, r.fuelType) + (r.fullTank ? '' : ' <span class="pill">Teil</span>'), 'num'],
      ['Preis', r => r.amount ? r.totalPrice / r.amount : 0, r => r.amount ? nf(r.totalPrice / r.amount, 3) : '–', 'num'],
      ['Betrag', r => r.totalPrice, r => money(r.totalPrice, v), 'num'],
      ['Verbrauch', r => per[r.id] ?? -1, r => consumption(v, r.fuelType, per[r.id]), 'num'],
      ['Kraftstoff', r => r.fuelType, r => esc(r.fuelType)],
      ['Tankstelle', r => r.stationBrand, r => esc(r.stationBrand) + (r.stationAddress ? `<br><span class="muted">${esc(r.stationAddress)}</span>` : '')],
    ], null, 'refuel');
}

function viewServices(v) {
  return table('srv', of(S.data.services, v.id), [
    ['Datum', s => s.timestamp, s => date(s.timestamp)],
    [dist(v), s => s.odometer, s => nf(s.odometer), 'num'],
    ['Arbeit', s => s.title, s => esc(s.title) + (s.note ? `<br><span class="muted">${esc(s.note)}</span>` : '')],
    receiptColumn,
    ['Kategorie', s => s.category, s => esc(s.category)],
    ['Werkstatt', s => s.workshop, s => esc(s.workshop)],
    ['Kosten', s => s.cost, s => money(s.cost, v), 'num'],
  ], null, 'service');
}

function viewTires(v) {
  const sets = of(S.data.tireSets, v.id);
  const tire = (b, m) => [b, m].filter(Boolean).join(' ');
  if (!sets.length) return '<div class="table-wrap"><div class="empty">Keine Radsätze.</div></div>';
  return sets.map(t => {
    const f = tire(t.brandFront, t.modelFront), r = tire(t.brandRear, t.modelRear);
    const same = f === r && t.sizeFront === t.sizeRear;
    const axle = (label, name, size, dot) => `<div class="row"><span class="muted">${label}</span><span>${esc(name) || '–'} ${size ? '· ' + esc(size) : ''} ${dot ? '<span class="muted">· DOT ' + esc(dot) + '</span>' : ''}</span></div>`;
    return `<div class="card"><h3>${esc(t.season) || 'Radsatz'}</h3>${same
      ? axle('Reifen', f, t.sizeFront, t.dotFront)
      : axle(v.vehicleType === 'Motorrad' ? 'Vorderrad' : 'Vorne', f, t.sizeFront, t.dotFront) + axle(v.vehicleType === 'Motorrad' ? 'Hinterrad' : 'Hinten', r, t.sizeRear, t.dotRear)}
      ${t.note ? `<p class="muted">${esc(t.note)}</p>` : ''}</div>`;
  }).join('');
}

let tripSel = null;
function viewTrips(v) {
  const trips = of(S.data.trips, v.id);
  const km = trips.reduce((a, t) => a + Math.max(0, t.endKm - t.startKm), 0);
  if (!tripSel || !trips.some(t => t.id === tripSel)) tripSel = latestTrips(v).find(t => S.routeOf[t.id])?.id || null;
  return `<p class="muted">${nf(trips.length)} Fahrten · ${nf(km)} ${dist(v)}</p>
    <div id="map" class="map">${tripSel ? '' : '<div class="empty">Keine aufgezeichnete Strecke.</div>'}</div>` +
    table('trip', trips, [
      ['Beginn', t => t.startTime, t => S.routeOf[t.id]
        ? `<a href="#" data-trip="${esc(t.id)}" class="${t.id === tripSel ? 'sel' : ''}">${dateTime(t.startTime)}</a>`
        : `${dateTime(t.startTime)} <span class="muted">· ohne Strecke</span>`],
      ['Strecke', t => t.startPlace + t.endPlace, t => esc(t.startPlace || '–') + ' → ' + esc(t.endPlace || '–')],
      [dist(v), t => t.endKm - t.startKm, t => nf(Math.max(0, t.endKm - t.startKm)), 'num'],
      ['Dauer', t => t.endTime - t.startTime, t => tripDuration(t)],
      ['Fahrer', t => t.driver, t => esc(t.driver)],
    ], null, 'trip');
}

/** Punkte einer Strecke; Fehler, wenn sie fehlt oder unlesbar ist. */
async function routePoints(name) {
  const r = await fetch(fileUrl('routes', name), { credentials: 'same-origin' });
  if (!r.ok) throw new Error('Strecke fehlt');
  const pts = decodePolyline((await r.text()).trim());
  if (pts.length < 2) throw new Error('Strecke leer');
  return pts;
}

let mapObj = null;
async function showRoute() {
  const el = document.getElementById('map');
  if (!el || !tripSel || !window.L) return;
  try {
    const pts = await routePoints(S.routeOf[tripSel]);
    if (!el.isConnected) return;
    if (mapObj) mapObj.remove();
    // Klein: Mausrad und Wischen gehören der Seite, sonst bliebe man beim Blättern in der Karte hängen
    mapObj = L.map(el, { scrollWheelZoom: false, dragging: !L.Browser.mobile });
    mapObj.attributionControl.setPrefix(false);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(mapObj);
    const line = L.polyline(pts, { color: '#1d5fd0', weight: 5, interactive: false }).addTo(mapObj);
    const end = (p, color) => L.circleMarker(p, { radius: 6, color, fillOpacity: 1, interactive: false }).addTo(mapObj);
    end(pts[0], '#1f7a45');
    end(pts[pts.length - 1], '#b3261e');
    mapObj.fitBounds(line.getBounds(), { padding: [20, 20] });
    mapObj.on('click', () => { if (!el.classList.contains('full')) enlargeMap(el, mapObj, line.getBounds()); });
  } catch {
    el.innerHTML = '<div class="empty">Strecke nicht lesbar.</div>';
  }
}

/** Karte über das ganze Fenster, mit Mausrad und Wischen; zurück mit ✕, Esc oder der Zurück-Taste. */
function enlargeMap(el, map, bounds) {
  const t = S.data.trips.find(x => x.id === tripSel), v = vehicle(t.vehicleId);
  const bar = document.createElement('div');
  bar.className = 'map-bar';
  bar.innerHTML = `<div><b>${esc(t.startPlace || '–')} → ${esc(t.endPlace || '–')}</b><br><span class="muted">${dateTime(t.startTime)} · ${tripDuration(t)} · ${nf(Math.max(0, t.endKm - t.startKm))} ${dist(v)}</span></div>
    <button class="btn" aria-label="Karte verkleinern">✕</button>`;
  L.DomEvent.disableClickPropagation(bar);
  const size = full => {
    el.classList.toggle('full', full);
    map.scrollWheelZoom[full ? 'enable' : 'disable']();
    if (full || !L.Browser.mobile) map.dragging.enable(); else map.dragging.disable();
    map.invalidateSize({ animate: false });
    map.fitBounds(bounds, full ? { paddingTopLeft: [40, 100], paddingBottomRight: [40, 40], animate: false } : { padding: [20, 20], animate: false });
  };
  const key = e => { if (e.key === 'Escape') history.back(); };
  const close = () => {
    removeEventListener('popstate', close);
    removeEventListener('keydown', key);
    bar.remove();
    if (el.isConnected) size(false);
  };
  el.append(bar);
  size(true);
  history.pushState(null, '');   // damit die Zurück-Taste am Handy nur die Karte schließt
  addEventListener('popstate', close);
  addEventListener('keydown', key);
  const button = bar.querySelector('button');
  button.addEventListener('click', () => history.back());
  button.focus();
}

function viewCosts(v) {
  const ex = of(S.data.expenses, v.id);
  const byCat = {};
  ex.forEach(e => { byCat[e.category] = (byCat[e.category] || 0) + e.amount; });
  const tiles = Object.entries(byCat).sort((a, b) => b[1] - a[1]).map(([c, x]) =>
    `<div class="tile"><div class="label">${esc(c)}</div><div class="value">${money(x, v)}</div></div>`).join('');
  return (tiles ? `<div class="tiles">${tiles}</div><h2>Einträge</h2>` : '') + table('exp', ex, [
    ['Datum', e => e.timestamp, e => date(e.timestamp)],
    ['Kategorie', e => e.category, e => esc(e.category)],
    ['Bezeichnung', e => e.title, e => esc(e.title) + (e.note ? `<br><span class="muted">${esc(e.note)}</span>` : '')],
    receiptColumn,
    ['Betrag', e => e.amount, e => money(e.amount, v), 'num'],
  ], null, 'expense');
}

function viewDocs(v) {
  const page = (p, i, n) => {
    const label = n > 1 ? `Seite ${i + 1}` : 'Öffnen';
    if (!p.available) return `<span class="page missing"><span class="thumb">fehlt</span>${n > 1 ? label : 'Datei fehlt'}</span>`;
    return `<a class="page" href="${fileUrl('attachments', p.name)}" target="_blank" rel="noopener"><span class="thumb">${fileThumb(p.name)}</span>${label}</a>`;
  };
  const docs = S.summaries[v.id].documents;
  if (!docs.length) return '<div class="card"><span class="muted">Keine Dokumente.</span></div>';
  const missing = docs.some(d => d.pages.some(p => !p.available));
  return (missing ? '<div class="note">Einige Dateien sind noch nicht in Garage angekommen. Gleichen Sie bitte das Gerät ab, auf dem das Dokument aufgenommen wurde.</div>' : '') +
    `<div class="cards">${docs.map(d => `<section class="card"><h3><span class="ic">${svg(SPEC_ICON.doc, 20)}</span><span>${esc(d.title)}${d.date ? `<br><span class="muted" style="font-weight:400">${date(d.date)}</span>` : ''}</span></h3>
      <div class="pages">${d.pages.map((p, i) => page(p, i, d.pages.length)).join('') || '<span class="muted">Keine Datei hinterlegt.</span>'}</div></section>`).join('')}</div>`;
}

// ---------------- Übergreifende Ansichten ----------------
function viewStats() {
  const years = {};
  for (const v of vehicles()) {
    const add = (ts, kind, x) => {
      const y = new Date(ts).getFullYear();
      years[y] = years[y] || {};
      const k = v.id;
      years[y][k] = years[y][k] || { fuel: 0, service: 0, other: 0 };
      years[y][k][kind] += x;
    };
    of(S.data.refuels, v.id).forEach(r => add(r.timestamp, 'fuel', r.totalPrice));
    of(S.data.services, v.id).forEach(s => add(s.timestamp, 'service', s.cost));
    of(S.data.expenses, v.id).forEach(e => add(e.timestamp, 'other', e.amount));
  }
  const ys = Object.keys(years).sort().reverse();
  if (!ys.length) return '<div class="table-wrap"><div class="empty">Noch keine Daten.</div></div>';
  return ys.map(y => {
    const rows = Object.entries(years[y]).map(([vid, c]) => ({ v: vehicle(vid), ...c, sum: c.fuel + c.service + c.other }));
    return `<h2>${y}</h2>` + table('y' + y, rows, [
      ['Fahrzeug', r => r.v.name, r => esc(r.v.name)],
      ['Kraftstoff', r => r.fuel, r => money(r.fuel, r.v), 'num'],
      ['Service', r => r.service, r => money(r.service, r.v), 'num'],
      ['Sonstiges', r => r.other, r => money(r.other, r.v), 'num'],
      ['Summe', r => r.sum, r => `<b>${money(r.sum, r.v)}</b>`, 'num'],
    ], { i: 4, dir: -1 });
  }).join('');
}

function viewImport() {
  return `<div class="card"><p>Import von Spritmonitor-Dateien und Kontoauszügen kommt in einer späteren Stufe.</p>
    <p class="muted">Bis dahin geht der Import wie gewohnt in der App.</p></div>`;
}

const KEEP = '\u0000keep';   // Passwort unverändert lassen
function viewSettings() {
  const nc = S.sync.nextcloud;
  const devices = S.devices.map(d => `<div class="row"><span>${esc(d.name)}
      <span class="muted">· ${d.lastSeen ? 'zuletzt ' + dateTime(d.lastSeen) : 'noch nicht verbunden'}</span></span>
      <button class="btn danger" data-del="${esc(d.id)}">Entfernen</button></div>`).join('');
  return `<h2>Nextcloud-Abgleich</h2>
    <div class="card">
      <p class="muted">Derselbe Ordner wie in der App unter „Synchronisation“. Garage gleicht dann wie ein weiteres Gerät mit Nextcloud ab.</p>
      <p id="ncStatus"></p>
      <form id="ncForm">
        <label>Server<input name="server" required inputmode="url" placeholder="cloud.example.org" value="${esc(nc?.server)}"></label>
        <div class="actions"><button type="button" class="btn${nc ? '' : ' primary'}" id="ncLogin">Bei Nextcloud anmelden</button></div>
        <label>Benutzername<input name="username" required autocomplete="off" value="${esc(nc?.username)}"></label>
        <label>App-Passwort<input name="password" type="password" autocomplete="new-password" ${nc ? 'placeholder="unverändert"' : 'required'}></label>
        <div class="row"><div><div class="muted">Ordner</div><b id="ncFolder"></b></div><button type="button" class="btn" id="ncPick">Ordner wählen</button></div>
        <label>Passwort der Verschlüsselung (nur wenn in der App eingeschaltet)<input name="e2ePassword" type="password" autocomplete="new-password" placeholder="${nc?.encrypted ? 'unverändert' : 'leer = keine Verschlüsselung'}"></label>
        <div class="actions"><button class="btn primary">Speichern und abgleichen</button>
          ${nc ? '<button type="button" class="btn danger" id="ncRemove">Entfernen</button>' : ''}</div>
      </form>
      <p id="ncMsg" aria-live="polite"></p>
    </div>
    <h2>Geräte</h2>
    <div class="card">
      <p class="muted">Jedes Gerät bekommt einen eigenen Schlüssel. Ein entferntes Gerät kommt sofort nicht mehr hinein.</p>
      ${devices || '<p class="muted">Noch kein Gerät verbunden.</p>'}
      <form id="devForm" class="actions"><input name="name" required placeholder="Name, z. B. Headunit" style="flex:1;max-width:280px"><button class="btn">+ Gerät</button></form>
      <div id="devToken" aria-live="polite"></div>
    </div>
    <h2>Konto</h2>
    <div class="card"><div class="row"><span class="muted">Angemeldet als</span><span>${esc(S.user)}${S.admin ? ' <span class="pill">Verwalter</span>' : ''}</span></div></div>`;
}

function bindSettings() {
  const msg = (t, ok) => { const m = document.getElementById('ncMsg'); m.className = ok ? 'ok' : 'err'; m.textContent = t; };
  const nc = S.sync.nextcloud;
  const f = document.getElementById('ncForm');
  let folder = nc?.folder || '';
  const showFolder = () => { document.getElementById('ncFolder').textContent = '/' + folder; };
  showFolder();
  renderSync();
  const values = () => {
    const d = Object.fromEntries(new FormData(f));
    if (nc && !d.password) d.password = KEEP;
    if (nc?.encrypted && !d.e2ePassword) d.e2ePassword = KEEP;
    return { ...d, folder };
  };
  document.getElementById('ncLogin').addEventListener('click', async () => {
    if (!f.server.value.trim()) return msg('Bitte zuerst den Server eintragen.', false);
    // Fenster sofort öffnen – nach dem Warten auf den Server würde es der Browser blockieren
    const win = window.open('', '_blank');
    try {
      const { loginUrl } = await post('/api/web/nextcloud/login', values());
      if (win) { win.opener = null; win.location.href = loginUrl; } else { msg('Der Browser hat das Anmeldefenster blockiert – bitte Pop-ups für Garage erlauben.', false); return; }
      msg('Bitte im neuen Fenster bei Nextcloud anmelden und den Zugriff erlauben …', true);
      for (let i = 0; i < 300 && f.isConnected; i++) {
        await new Promise(r => setTimeout(r, 2000));
        const r = await post('/api/web/nextcloud/login/poll');
        if (!r.loginName) continue;
        f.username.value = r.loginName;
        f.password.value = r.appPassword;
        return msg(`Angemeldet als ${r.loginName}. Jetzt den Ordner wählen und speichern.`, true);
      }
      if (f.isConnected) msg('Die Anmeldung ist abgelaufen – bitte erneut versuchen.', false);
    } catch (err) { if (win && !win.closed) win.close(); msg(err.message, false); }
  });
  document.getElementById('ncPick').addEventListener('click', () => pickFolder(values(), x => { folder = x; showFolder(); msg('Zum Übernehmen bitte speichern.', true); }));
  f.addEventListener('submit', async e => {
    e.preventDefault();
    msg('Gleiche ab …', true);
    try { const r = await post('/api/web/nextcloud', values()); await reload(); msg(r.message, r.ok); }
    catch (err) { msg(err.message, false); }
  });
  document.getElementById('ncRemove')?.addEventListener('click', async () => {
    try { const r = await api('/api/web/nextcloud', { method: 'DELETE' }); await reload(); msg(r.message, true); }
    catch (err) { msg(err.message, false); }
  });
  const df = document.getElementById('devForm');
  df?.addEventListener('submit', async e => {
    e.preventDefault();
    try {
      const r = await api('/api/web/devices', { method: 'POST', body: JSON.stringify({ name: new FormData(df).get('name') }) });
      await reload();
      document.getElementById('devToken').innerHTML = `<div class="note"><p>Schlüssel für „${esc(r.device.name)}“ – er wird nur jetzt angezeigt:</p><p><code>${esc(r.token)}</code></p></div>`;
    } catch (err) { document.getElementById('devToken').innerHTML = `<p class="err">${esc(err.message)}</p>`; }
  });
  document.querySelectorAll('[data-del]').forEach(b => b.addEventListener('click', async () => {
    try { await api('/api/web/devices/' + encodeURIComponent(b.dataset.del), { method: 'DELETE' }); await reload(); }
    catch (err) { alertInline(err.message); }
  }));
}

/** Ordnerauswahl wie in der App: hinein, zurück, neuen Ordner anlegen, übernehmen. */
function pickFolder(access, done) {
  let path = access.folder;
  const ov = document.createElement('div');
  ov.className = 'overlay';
  ov.innerHTML = `<div class="dialog picker" role="dialog" aria-label="Ordner wählen"><h2>Ordner wählen</h2><div class="path"></div><div class="list"></div>
      <form class="new-folder"><input name="name" placeholder="Neuer Ordner" aria-label="Neuer Ordner"><button class="btn">Anlegen</button></form>
      <p class="err" aria-live="polite"></p>
      <div class="foot"><div class="right"><button type="button" class="btn cancel">Abbrechen</button><button type="button" class="btn primary use">Diesen Ordner verwenden</button></div></div></div>`;
  document.body.appendChild(ov);
  const el = c => ov.querySelector(c);
  const close = () => ov.remove();
  const join = n => (path ? path + '/' : '') + n;
  const row = (icon, name, to) => { const b = document.createElement('button'); b.type = 'button'; b.innerHTML = `${svg(icon, 20)}<span>${esc(name)}</span>`; b.addEventListener('click', () => open(to)); return b; };
  async function open(to) {
    path = to;
    el('.path').textContent = '/' + path;
    el('.err').textContent = '';
    el('.use').disabled = true;
    const list = el('.list');
    list.innerHTML = '<p class="muted">Wird geladen …</p>';
    const back = path ? [row(ICON.back, 'Übergeordneter Ordner', path.split('/').slice(0, -1).join('/'))] : [];
    try {
      const { folders } = await post('/api/web/nextcloud/folders', { ...access, folder: to });
      if (to !== path) return;   // inzwischen weitergeklickt
      list.replaceChildren(...back, ...folders.map(n => row(ICON.folder, n, join(n))));
      if (!folders.length) list.insertAdjacentHTML('beforeend', '<p class="muted">Keine Unterordner.</p>');
      el('.use').disabled = false;
    } catch (err) { if (to === path) { list.replaceChildren(...back); el('.err').textContent = err.message; } }
  }
  el('.new-folder').addEventListener('submit', async e => {
    e.preventDefault();
    const input = e.target.elements.name, name = input.value.replace(/\//g, '').trim();
    if (!name) return;
    try { await post('/api/web/nextcloud/folders/new', { ...access, folder: join(name) }); input.value = ''; open(join(name)); }
    catch (err) { el('.err').textContent = err.message; }
  });
  el('.cancel').addEventListener('click', close);
  el('.use').addEventListener('click', () => { close(); done(path); });
  ov.addEventListener('click', e => { if (e.target === ov) close(); });
  ov.addEventListener('keydown', e => { if (e.key === 'Escape') close(); });
  open(path);
  el('.cancel').focus();
}

const alertInline = t => { document.getElementById('devToken').innerHTML = `<p class="err">${esc(t)}</p>`; };

// ---------------- Bearbeiten ----------------
const FUELS = ['Super E5', 'Super E10', 'Super Plus', 'Premium', 'Diesel', 'Premium-Diesel', 'HVO100', 'LPG', 'CNG', 'Strom'];
const SERVICE_CATS = ['Wartung', 'Reparatur', 'Reifen', 'HU/AU', 'Öl', 'Pflege', 'Zubehör', 'Sonstiges'];
const EXPENSE_CATS = ['Versicherung', 'Steuer', 'Parken', 'Maut', 'Wäsche', 'Finanzierung', 'Gebühren', 'Sonstiges'];
/** Felder je Art: [Schlüssel, Bezeichnung, Typ, Pflicht?, Auswahl] */
const FORMS = {
  refuel: { list: 'refuels', view: 'betankungen', title: 'Betankung', fields: v => [
    ['timestamp', 'Datum', 'datetime', true], ['odometer', 'Kilometerstand', 'int', true],
    ['amount', `Menge (${amountUnit(v, v.defaultFuelType)})`, 'dec', true], ['totalPrice', `Betrag (${v.currency || '€'})`, 'dec', true],
    ['fuelType', 'Kraftstoff', 'select', true, FUELS], ['stationBrand', 'Tankstelle', 'text'],
    ['stationAddress', 'Adresse', 'text', false, null, true],
    ['fullTank', 'Vollgetankt', 'bool'], ['missedPrevious', 'Vorherige Betankung fehlt', 'bool'],
    ['note', 'Notiz', 'text', false, null, true],
  ], fresh: v => ({ fuelType: v.defaultFuelType, fullTank: true, timestamp: Date.now(), odometer: S.summaries[v.id]?.odometer || 0 }) },
  service: { list: 'services', view: 'service', title: 'Service-Eintrag', fields: () => [
    ['timestamp', 'Datum', 'date', true], ['odometer', 'Kilometerstand', 'int', true],
    ['title', 'Arbeit', 'text', true], ['category', 'Kategorie', 'select', true, SERVICE_CATS],
    ['cost', 'Kosten', 'dec'], ['workshop', 'Werkstatt', 'text'], ['note', 'Notiz', 'text', false, null, true],
  ], fresh: v => ({ category: 'Wartung', timestamp: Date.now(), odometer: S.summaries[v.id]?.odometer || 0 }) },
  expense: { list: 'expenses', view: 'kosten', title: 'Kosten', fields: () => [
    ['timestamp', 'Datum', 'date', true], ['category', 'Kategorie', 'select', true, EXPENSE_CATS],
    ['title', 'Bezeichnung', 'text'], ['amount', 'Betrag', 'dec', true], ['note', 'Notiz', 'text', false, null, true],
  ], fresh: () => ({ category: 'Sonstiges', timestamp: Date.now() }) },
  trip: { list: 'trips', view: 'fahrtenbuch', title: 'Fahrt', fields: () => [
    ['startTime', 'Beginn', 'datetime', true], ['endTime', 'Ende', 'datetime', true],
    ['startKm', 'km am Beginn', 'int', true], ['endKm', 'km am Ende', 'int', true],
    ['startPlace', 'Von', 'text'], ['endPlace', 'Nach', 'text'], ['driver', 'Fahrer', 'text', false, null, true],
  ], fresh: v => { const t = Date.now(); const km = S.summaries[v.id]?.odometer || 0; return { startTime: t - 3600000, endTime: t, startKm: km, endKm: km }; } },
};

/** Neue Kennung wie in der App (UUID v4); getRandomValues geht auch ohne HTTPS. */
const uuid = () => { const b = crypto.getRandomValues(new Uint8Array(16)); b[6] = (b[6] & 15) | 64; b[8] = (b[8] & 63) | 128;
  const h = [...b].map(x => x.toString(16).padStart(2, '0')).join(''); return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`; };
const pad = n => String(n).padStart(2, '0');
const toLocal = (ms, withTime) => { const d = new Date(ms || Date.now()); const s = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; return withTime ? `${s}T${pad(d.getHours())}:${pad(d.getMinutes())}` : s; };
const parseNum = s => { const t = String(s).trim().replace(/\s/g, ''); if (!t) return null; const n = Number(t.includes(',') ? t.replace(/\./g, '').replace(',', '.') : t); return isNaN(n) ? NaN : n; };

function openForm(kind, id) {
  const f = FORMS[kind];
  const v = vehicle(route.v);
  const rec = id ? S.data[f.list].find(x => x.id === id) : { id: uuid(), vehicleId: v.id, ...f.fresh(v) };
  const fields = f.fields(v);
  const input = ([k, label, type, req, opts, wide]) => {
    const val = rec[k];
    const ctl = type === 'bool' ? `<input type="checkbox" name="${k}" ${val ? 'checked' : ''}>`
      : type === 'select' ? `<select name="${k}">${[...new Set([...(opts || []), val].filter(Boolean))].map(o => `<option ${o === val ? 'selected' : ''}>${esc(o)}</option>`).join('')}</select>`
      : type === 'datetime' ? `<input type="datetime-local" name="${k}" value="${toLocal(val, true)}">`
      : type === 'date' ? `<input type="date" name="${k}" value="${toLocal(val, false)}">`
      : `<input name="${k}" ${type === 'int' || type === 'dec' ? 'inputmode="decimal"' : ''} value="${val == null ? '' : esc(type === 'dec' ? nf(val, 2).replace(/\./g, '') : type === 'int' ? val : val)}">`;
    return type === 'bool' ? `<label class="check wide">${ctl} ${label}</label>`
      : `<label class="${wide ? 'wide' : ''}">${label}${req ? '' : ' <span class="muted">(optional)</span>'}${ctl}<span class="field-err" data-err="${k}"></span></label>`;
  };
  const ov = document.createElement('div');
  ov.className = 'overlay';
  ov.innerHTML = `<form class="dialog" novalidate><h2>${f.title} ${id ? 'bearbeiten' : 'anlegen'}</h2>
      <div class="grid">${fields.map(input).join('')}</div>
      <p class="err" id="formErr" aria-live="polite"></p>
      <div class="foot">${id ? '<button type="button" class="btn danger" id="del">Löschen</button>' : ''}
        <div class="right"><button type="button" class="btn" id="cancel">Abbrechen</button><button class="btn primary">Speichern</button></div></div></form>`;
  document.body.appendChild(ov);
  const form = ov.querySelector('form');
  const close = () => ov.remove();
  ov.addEventListener('click', e => { if (e.target === ov) close(); });
  ov.querySelector('#cancel').addEventListener('click', close);
  ov.addEventListener('keydown', e => { if (e.key === 'Escape') close(); });
  form.querySelector('input,select')?.focus();
  const send = async r => {
    try { await api('/api/web/save', { method: 'POST', body: JSON.stringify({ [f.list]: [r] }) }); close(); await reload(); }
    catch (err) { ov.querySelector('#formErr').textContent = err.message; }
  };
  ov.querySelector('#del')?.addEventListener('click', e => {
    if (e.currentTarget.dataset.sure) return send({ ...rec, deleted: true });
    e.currentTarget.dataset.sure = '1';
    e.currentTarget.textContent = 'Wirklich löschen?';
  });
  form.addEventListener('input', e => { const m = form.querySelector(`[data-err="${e.target.name}"]`); if (m) m.textContent = ''; });
  form.addEventListener('submit', e => {
    e.preventDefault();
    const out = { ...rec };
    let ok = true;
    for (const [k, , type, req] of fields) {
      const el = form.elements[k];
      const err = msg => { ok = false; form.querySelector(`[data-err="${k}"]`).textContent = msg; };
      if (type === 'bool') { out[k] = el.checked; continue; }
      const raw = el.value.trim();
      if (req && !raw) { err('Bitte ausfüllen'); continue; }
      if (type === 'int' || type === 'dec') {
        const n = parseNum(raw);
        if (raw && (isNaN(n) || n < 0)) { err('Keine gültige Zahl'); continue; }
        out[k] = n == null ? 0 : (type === 'int' ? Math.round(n) : n);
      } else if (type === 'date' || type === 'datetime') {
        const t = new Date(type === 'date' ? raw + 'T12:00' : raw).getTime();
        if (isNaN(t)) { err('Kein gültiges Datum'); continue; }
        out[k] = t;
      } else out[k] = raw;
    }
    if (kind === 'trip' && ok && out.endKm < out.startKm) { ok = false; form.querySelector('[data-err="endKm"]').textContent = 'Kleiner als am Beginn'; }
    if (kind === 'trip' && ok && out.endTime < out.startTime) { ok = false; form.querySelector('[data-err="endTime"]').textContent = 'Vor dem Beginn'; }
    if (ok) send(out);
  });
}

// ---------------- Ablauf ----------------
const VIEWS = { uebersicht: viewOverview, steckbrief: viewSpecs, betankungen: viewRefuels, service: viewServices, reifen: viewTires, fahrtenbuch: viewTrips, kosten: viewCosts, dokumente: viewDocs };
const GVIEWS = { auswertung: viewStats, import: viewImport, einstellungen: viewSettings };

/** Foto im Kopf: beginnt mit dem Hauptbild und wechselt mit jeder Ansicht, nicht beim bloßen Auffrischen. */
let photoTurn = { v: null, i: 0 };
function nextPhoto() {
  photoTurn = { v: route.v, i: photoTurn.v === route.v ? photoTurn.i + 1 : 0 };
}
/** Der Kopf bleibt beim Wechsel der Ansicht stehen: So gleiten Höhe und Foto, nur Text und Knöpfe sind neu. */
function renderHero(c, v, buttons) {
  if (!c.querySelector('.hero')) c.innerHTML = '<header class="hero"><div class="shots"></div><h1></h1></header><div id="view"></div>';
  const head = c.querySelector('.hero'), home = route.view === 'uebersicht';
  const plate = v.plate ? `<span class="plate">${esc(v.plate)}</span>` : '';
  const name = esc(v.name || 'Fahrzeug');
  head.classList.toggle('low', !home);
  head.querySelector('h1').innerHTML = (home ? `${name} ${plate}` : `<span class="crumb">${name} ${plate}</span>${CATS.find(x => x[0] === route.view)[1]}`) + `<span class="buttons">${buttons}</span>`;
  const list = photos(v);
  showPhoto(head.querySelector('.shots'), list[photoTurn.i % list.length]);
  const next = list[(photoTurn.i + 1) % list.length];
  if (next) new Image().src = fileUrl('photos', next.name);   // schon laden, damit der nächste Wechsel sofort beginnt
}

/** Neues Foto über das alte blenden; das alte bleibt darunter stehen, bis das neue ganz da ist. */
async function showPhoto(box, p) {
  const wanted = p?.name || '';
  if (box.dataset.shown === wanted) return;
  const first = box.dataset.shown === undefined;
  box.dataset.shown = wanted;
  const old = [...box.children];
  const clear = () => old.forEach(x => x.remove());
  if (!p) {   // Fahrzeug ohne Foto: die Landschaft dahinter wird sichtbar
    old.forEach(x => x.classList.remove('in'));
    return void setTimeout(clear, FADE);
  }
  const img = new Image();
  img.alt = '';
  img.src = fileUrl('photos', p.name);
  img.style.objectPosition = `${p.x}% ${p.y}%`;
  try { await img.decode(); } catch { if (!first) clear(); return; }
  if (box.dataset.shown !== wanted) return;   // inzwischen weitergeklickt
  box.append(img);
  img.getBoundingClientRect();                // Ausgangszustand festhalten, sonst entfällt die Überblendung
  img.classList.add('in');
  setTimeout(clear, FADE);
}
const FADE = 1200;   // wie die Dauer in app.css

function render() {
  renderSidebar();
  renderSync();
  const c = document.getElementById('content');
  const v = route.v && vehicle(route.v);
  if (v && !v.deleted) {
    if (!VIEWS[route.view]) route.view = 'uebersicht';
    const home = route.view === 'uebersicht';
    const kind = home ? 'refuel' : Object.keys(FORMS).find(k => FORMS[k].view === route.view);
    const add = kind ? `<button class="btn primary new" data-new="${kind}">+ ${FORMS[kind].title}</button>` : '';
    renderHero(c, v, exportButton() + add);
    document.getElementById('view').innerHTML = VIEWS[route.view](v);
    if (home) bindOverview();
    if (route.view === 'steckbrief') bindSpecs();
  } else {
    const g = GLOBAL.find(x => x[0] === route.view) || GLOBAL[2];
    c.innerHTML = `<h1>${g[1]}${g[0] === 'auswertung' ? `<span class="buttons">${exportButton()}</span>` : ''}</h1>` + GVIEWS[g[0]]();
    if (g[0] === 'einstellungen') bindSettings();
  }
  bindSort();
  bindThumbs();
  document.getElementById('export')?.addEventListener('click', () => openExport(v || null, route.view));
  document.querySelector('[data-new]')?.addEventListener('click', e => openForm(e.currentTarget.dataset.new, null));
  document.querySelectorAll('tr[data-edit]').forEach(tr => {
    const open = e => { if (e.target.closest('a')) return; openForm(tr.dataset.edit, tr.dataset.id); };
    tr.addEventListener('click', open);
    tr.addEventListener('keydown', e => { if (e.key === 'Enter') open(e); });
  });
  if (mapObj && !document.getElementById('map')?.contains(mapObj.getContainer())) { mapObj.remove(); mapObj = null; }
  document.querySelectorAll('[data-trip]').forEach(x => x.addEventListener('click', e => { e.preventDefault(); tripSel = x.dataset.trip; render(); }));
  if (route.view === 'fahrtenbuch') showRoute();
  const q = document.getElementById('q');
  q?.addEventListener('input', () => { store.set('q.ref', q.value); const pos = q.selectionStart; render(); const n = document.getElementById('q'); n.focus(); n.setSelectionRange(pos, pos); });
  document.getElementById('sidebar').classList.remove('open');
  document.getElementById('menuToggle').setAttribute('aria-expanded', 'false');
}

// ---------------- Abgleich-Anzeige ----------------
/** Wie in der App: drehende Pfeile, grüner Haken, solange es klappt, rotes Dreieck nach einem Fehler. */
let syncDoneUntil = 0;
function renderSync() {
  const nc = S.sync.nextcloud;
  const b = document.getElementById('sync'), line = document.getElementById('syncLine');
  b.hidden = !nc;
  const failed = nc && !nc.running && nc.lastSync > 0 && !nc.lastOk;
  const ok = nc && !nc.running && nc.lastSync > 0 && nc.lastOk;
  b.className = 'sync' + (nc?.running ? ' running' : '') + (failed ? ' failed' : '');
  b.title = !nc ? '' : nc.running ? 'Abgleich läuft' : 'Jetzt mit Nextcloud abgleichen' + (nc.lastSync ? ` (zuletzt ${dateTime(nc.lastSync)})` : '');
  b.setAttribute('aria-label', b.title);
  if (!b.firstChild) b.innerHTML = `<span class="arrows">${svg(ICON.sync, 22)}</span><span class="badge" hidden></span>`;
  const badge = b.querySelector('.badge');
  badge.hidden = !ok && !failed;
  badge.className = 'badge ' + (ok ? 'ok' : 'bad');
  badge.innerHTML = ok ? svg(ICON.check, 13) : failed ? svg(ICON.warn, 13) : '';
  const [text, cls] = !nc ? ['', ''] : nc.running ? ['Gleicht mit Nextcloud ab …', ''] : failed ? [nc.lastMessage, 'err']
    : Date.now() < syncDoneUntil ? ['Mit Nextcloud abgeglichen', 'ok'] : ['', ''];
  line.className = 'sync-line ' + cls;
  if (line.textContent !== text) line.textContent = text;
  const st = document.getElementById('ncStatus');
  if (st) {
    st.className = nc?.running || !nc ? 'muted' : nc.lastOk ? 'ok' : 'err';
    st.textContent = !nc ? 'Noch nicht eingerichtet.' : nc.running ? 'Abgleich läuft …'
      : nc.lastSync ? `${nc.lastMessage} · ${dateTime(nc.lastSync)}` : 'Noch nicht abgeglichen.';
  }
}

/** Zustand holen; gibt es neue Daten (z. B. von einem Gerät), die Ansicht auffrischen – nie mitten in einer Eingabe. */
async function refreshSync() {
  const before = S.sync;
  const now = await api('/api/web/sync-state');
  const editing = document.querySelector('.overlay, .map.full') || document.activeElement?.matches('input, select') || route.view === 'einstellungen';
  if (before.nextcloud?.running && now.nextcloud && !now.nextcloud.running && now.nextcloud.lastOk) syncDoneUntil = Date.now() + 5000;
  if ((now.seq !== S.sync.seq || now.files !== S.sync.files) && !editing) return reload();
  // Zähler nur beim Neuladen übernehmen, sonst ginge der Hinweis auf neue Daten verloren
  S.sync.nextcloud = now.nextcloud;
  renderSync();
}
async function syncLoop() {
  if (!document.hidden) { try { await refreshSync(); } catch { /* beim nächsten Mal */ } }
  setTimeout(syncLoop, S.sync.nextcloud?.running || Date.now() < syncDoneUntil ? 1000 : 10000);
}
document.getElementById('sync').addEventListener('click', async () => {
  if (S.sync.nextcloud.running) return;
  S.sync.nextcloud.running = true;
  renderSync();
  try {
    const r = await post('/api/web/nextcloud/sync');
    if (r.ok) { syncDoneUntil = Date.now() + 5000; setTimeout(renderSync, 5100); }
  } catch { /* der Grund steht im Zustand */ }
  await refreshSync().catch(() => { S.sync.nextcloud.running = false; renderSync(); });
});

async function reload() {
  const next = await api('/api/web/state');
  // Server inzwischen aktualisiert: Diese Seite ist noch die alte und passt nicht mehr zu seinen Daten
  if (next.version !== S.version) return location.reload();
  S = next;
  render();
}

window.addEventListener('hashchange', () => { parseHash(); nextPhoto(); render(); });
document.getElementById('menuToggle').addEventListener('click', () => {
  const sb = document.getElementById('sidebar');
  const open = sb.classList.toggle('open');
  document.getElementById('menuToggle').setAttribute('aria-expanded', String(open));
});

(async () => {
  try {
    S = await api('/api/web/state');
    parseHash();
    nextPhoto();
    render();
    setTimeout(syncLoop, 3000);
  } catch (e) {
    if (e.message !== 'abgemeldet') document.getElementById('content').innerHTML = `<p class="err">${esc(e.message)}</p>`;
  }
})();
