// Garage – Strecken: Dateien der App lesen, Karte im Fahrtenbuch mit Abschnitten, Pins und Vollbild.
// Nutzt die Hilfen aus app.js.
'use strict';

/** Streckenfarben je Abschnitt (nach jeder Pause die nächste) und Farben der Pins, wie in der App. */
const ROUTE_COLORS = ['#1a3fb8', '#8e24aa', '#c2185b', '#00838f', '#455a64'];
const PIN = { start: '#1d9e75', end: '#d85a30', pause: '#ba7517' };
const PAUSE_MS = 5 * 60000;   // kürzere Lücken sind Ampeln und Stau

/** Fortlaufende Differenzen im Zeichenformat der Google-Polyline. */
function* differences(s) {
  let i = 0;
  while (i < s.length) {
    let value = 0, factor = 1, b;
    // Ohne Bit-Operationen: Uhrzeiten sind größer als 32 Bit
    do { b = s.charCodeAt(i++) - 63; value += (b & 0x1f) * factor; factor *= 32; } while (b >= 0x20);
    yield value % 2 ? -(value + 1) / 2 : value / 2;
  }
}
function decodePolyline(s) {
  const d = [...differences(s)], out = [];
  let lat = 0, lon = 0;
  for (let i = 0; i + 1 < d.length; i += 2) { lat += d[i]; lon += d[i + 1]; out.push([lat / 1e5, lon / 1e5]); }
  return out;
}
/** Uhrzeiten zu den Punkten, in Millisekunden. */
function decodeTimes(s) { let t = 0; return [...differences(s)].map(d => (t += d) * 1000); }

/** Punkte einer Strecke; Fehler, wenn sie fehlt oder unlesbar ist. */
async function routePoints(name) {
  const r = await fetch(fileUrl('routes', name), { credentials: 'same-origin' });
  if (!r.ok) throw new Error('Strecke fehlt');
  const pts = decodePolyline((await r.text()).trim());
  if (pts.length < 2) throw new Error('Strecke leer');
  return pts;
}
/** Uhrzeiten einer Strecke; null bei Aufzeichnungen aus älteren App-Versionen. */
async function routeTimes(name, count) {
  const r = await fetch(fileUrl('routes', name.replace(/\.poly$/, '.ptime')), { credentials: 'same-origin' });
  const times = r.ok ? decodeTimes((await r.text()).trim()) : [];
  return times.length === count ? times : null;
}

/** Strecke an den Pausen teilen; der nächste Abschnitt beginnt am letzten Punkt vor der Pause. */
function sections(pts, times) {
  const parts = [[pts[0]]], pauses = [];
  for (let i = 1; i < pts.length; i++) {
    const gap = times ? times[i] - times[i - 1] : 0;
    if (gap >= PAUSE_MS) {
      pauses.push({ at: pts[i - 1], ms: gap });
      if (parts[parts.length - 1].length > 1) parts.push([pts[i - 1]]);
    }
    parts[parts.length - 1].push(pts[i]);
  }
  return { parts, pauses };
}

const clock = ms => new Date(ms).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' });
const minutesText = min => min >= 60 ? `${Math.floor(min / 60)} h ${min % 60} min` : `${min} min`;
/** Punkt mit Schild; beim Ziel darunter, damit es bei Rundfahrten den Start nicht verdeckt. */
const pin = (at, kind, label) => L.marker(at, {
  interactive: false, keyboard: false, zIndexOffset: kind === 'pause' ? 0 : 100,
  icon: L.divIcon({ className: 'pin ' + kind, iconSize: [0, 0], html: `<i style="background:${PIN[kind]}"></i><span style="border-color:${PIN[kind]}">${esc(label)}</span>` }),
});

let mapObj = null;
async function showRoute() {
  const el = document.getElementById('map');
  if (!el || !tripSel || !window.L) return;
  const t = S.data.trips.find(x => x.id === tripSel);
  try {
    const name = S.routeOf[t.id], pts = await routePoints(name), times = await routeTimes(name, pts.length).catch(() => null);
    if (!el.isConnected || t.id !== tripSel) return;
    if (mapObj) mapObj.remove();
    // Klein: Mausrad und Wischen gehören der Seite, sonst bliebe man beim Blättern in der Karte hängen
    const map = mapObj = L.map(el, { scrollWheelZoom: false, dragging: !L.Browser.mobile });
    map.attributionControl.setPrefix(false);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(map);
    const { parts, pauses } = sections(pts, times), line = (p, color, weight) => L.polyline(p, { color, weight, interactive: false }).addTo(map);
    parts.forEach(p => line(p, '#fff', 8));
    parts.forEach((p, i) => line(p, ROUTE_COLORS[i % ROUTE_COLORS.length], 5));
    pauses.forEach(p => pin(p.at, 'pause', 'Pause ' + minutesText(Math.round(p.ms / 60000))).addTo(map));
    pin(pts[0], 'start', 'Start ' + clock(t.startTime)).addTo(map);
    pin(pts[pts.length - 1], 'end', 'Ziel ' + clock(t.endTime)).addTo(map);
    const bounds = L.latLngBounds(pts);
    map.fitBounds(bounds, SMALL);
    map.on('click', () => { if (!el.classList.contains('full')) enlargeMap(el, map, bounds, t); });
  } catch {
    el.innerHTML = '<div class="empty">Strecke nicht lesbar.</div>';
  }
}
/** Rand um die Strecke, damit auch die Schilder ins Bild passen. */
const SMALL = { padding: [50, 45], animate: false };
const LARGE = { paddingTopLeft: [30, 130], paddingBottomRight: [30, 60], animate: false };

/** Karte über das ganze Fenster, mit Mausrad und Wischen; zurück mit ✕, Esc oder der Zurück-Taste. */
function enlargeMap(el, map, bounds, t) {
  const v = vehicle(t.vehicleId);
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
    map.fitBounds(bounds, full ? LARGE : SMALL);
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
