// Grundlagen der Weboberfläche: Bereiche, Symbole, Zahlen und Daten in deutscher Schreibweise, Zugriff auf den Server.
// Alle Texte aus den Daten laufen über esc().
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
  ['auswertung', 'Auswertung'],
];
const GLOBAL = [
  ['auswertung', 'Auswertung', 'M4 20V10M10 20V4M16 20v-7M22 20H2'],
  ['import', 'Import', 'M12 3v12m0 0l-4-4m4 4l4-4M4 21h16'],
  ['benutzer', 'Benutzer', 'M16 19v-1a4 4 0 00-4-4H6a4 4 0 00-4 4v1M9 10a3.5 3.5 0 100-7 3.5 3.5 0 000 7zM22 19v-1a4 4 0 00-3-3.8M15.5 3.2a3.5 3.5 0 010 6.6'],
  ['einstellungen', 'Einstellungen', 'M12 15a3 3 0 100-6 3 3 0 000 6zM19.4 15a1.7 1.7 0 00.3 1.8l.1.1a2 2 0 11-2.8 2.8l-.1-.1a1.7 1.7 0 00-1.8-.3 1.7 1.7 0 00-1 1.5V21a2 2 0 11-4 0v-.1a1.7 1.7 0 00-1.1-1.5 1.7 1.7 0 00-1.8.3l-.1.1a2 2 0 11-2.8-2.8l.1-.1a1.7 1.7 0 00.3-1.8 1.7 1.7 0 00-1.5-1H3a2 2 0 110-4h.1a1.7 1.7 0 001.5-1.1 1.7 1.7 0 00-.3-1.8l-.1-.1a2 2 0 112.8-2.8l.1.1a1.7 1.7 0 001.8.3H9a1.7 1.7 0 001-1.5V3a2 2 0 114 0v.1a1.7 1.7 0 001 1.5 1.7 1.7 0 001.8-.3l.1-.1a2 2 0 112.8 2.8l-.1.1a1.7 1.7 0 00-.3 1.8V9a1.7 1.7 0 001.5 1H21a2 2 0 110 4h-.1a1.7 1.7 0 00-1.5 1z'],
];
/** „Benutzer“ gibt es nur für Verwalter. */
const globals = () => GLOBAL.filter(g => g[0] !== 'benutzer' || S.admin);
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
/** Fahrzeuge in der gewählten Reihenfolge, Archivierte zuletzt (so geordnet kommen sie vom Server). */
const vehicles = () => live(S.data.vehicles);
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
document.addEventListener('error', e => { if (e.target.dataset?.instead) e.target.replaceWith(e.target.dataset.instead); }, true);
const receipts = names => (names || '').split('|').filter(n => n && S.attachments.includes(n));
/** Spalte mit den Belegen eines Eintrags, klein und zum Öffnen. */
const receiptColumn = ['Belege', x => receipts(x.attachments).length, x => `<div class="receipts">${receipts(x.attachments).map((n, i) =>
  `<a class="receipt" href="${fileUrl('attachments', n)}" target="_blank" rel="noopener" title="Beleg ${i + 1} öffnen" aria-label="Beleg ${i + 1} öffnen">${fileThumb(n)}</a>`).join('')}</div>`];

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
