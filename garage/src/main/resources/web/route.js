// Garage – Strecken: Dateien der App lesen, Karte im Fahrtenbuch mit Geschwindigkeit, Pins und Vollbild.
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
/** Geschwindigkeiten zu den Punkten in km/h, um 1 erhöht gespeichert; 0 = nicht gemessen. */
function decodeSpeeds(s) { let v = 0; return [...differences(s)].map(d => (v += d) > 0 ? v - 1 : null); }

/** Punkte einer Strecke; Fehler, wenn sie fehlt oder unlesbar ist. */
async function routePoints(name) {
  const r = await fetch(fileUrl('routes', name), { credentials: 'same-origin' });
  if (!r.ok) throw new Error('Strecke fehlt');
  const pts = decodePolyline((await r.text()).trim());
  if (pts.length < 2) throw new Error('Strecke leer');
  return pts;
}
/** Angaben zu den Punkten aus einer eigenen Datei; null bei Aufzeichnungen aus älteren App-Versionen. */
async function routeExtra(name, ext, decode) {
  const r = await fetch(fileUrl('routes', name.replace(/\.poly$/, ext)), { credentials: 'same-origin' });
  return r.status === 200 ? decode((await r.text()).trim()) : null;
}
/** Strecke mit Uhrzeiten und Geschwindigkeiten; was nicht zu den Punkten passt, bleibt weg. */
async function loadRoute(name) {
  const [pts, times, speeds] = await Promise.all([routePoints(name),
    routeExtra(name, '.ptime', decodeTimes).catch(() => null), routeExtra(name, '.pspeed', decodeSpeeds).catch(() => null)]);
  const fitting = x => x?.length === pts.length ? x : null;
  return { pts, times: fitting(times), speeds: fitting(speeds) };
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

// ---------------- Geschwindigkeit ----------------
/** Stufen und Farben wie in der App (RouteSpeed), langsam (hell) nach schnell (dunkel). */
const SPEED_LIMITS = { km: [30, 50, 70, 100], mi: [20, 30, 45, 60] };
const SPEED_COLORS = ['#86b6ef', '#5598e7', '#2a78d6', '#1c5cab', '#0d366b'];
const speedUnit = v => dist(v) === 'mi' ? 'mph' : 'km/h';
const shownSpeed = (kmh, v) => Math.round(dist(v) === 'mi' ? kmh / 1.609344 : kmh);

/**
 * Geschwindigkeit entlang der Strecke: gemessen (ab App 1.33), sonst aus Weg und Zeit zwischen zwei Punkten.
 * sections: Punkte { at, t, kmh }, an Pausen geteilt; runs: Stücke gleicher Stufe. null ohne Uhrzeiten.
 */
function speedAlong(pts, times, speeds, v) {
  if (!times) return null;
  const measured = !!speeds?.some(x => x != null), limits = SPEED_LIMITS[dist(v)] || SPEED_LIMITS.km;
  const sections = [[]], runs = [], point = i => { if (speeds[i] != null) sections.at(-1).push({ at: pts[i], t: times[i], kmh: speeds[i] }); };
  if (measured) point(0);
  for (let i = 1; i < pts.length; i++) {
    const ms = times[i] - times[i - 1], pause = ms >= PAUSE_MS;
    let kmh = null;
    if (!pause && measured) {
      const known = [speeds[i - 1], speeds[i]].filter(x => x != null);
      if (known.length) kmh = Math.round(known.reduce((a, b) => a + b, 0) / known.length);
    } else if (!pause && ms > 0) kmh = Math.round(L.latLng(pts[i - 1]).distanceTo(pts[i]) / ms * 3600);
    if (pause && sections.at(-1).length) sections.push([]);
    if (measured) point(i);
    else if (kmh != null) sections.at(-1).push({ at: [0, 1].map(k => (pts[i - 1][k] + pts[i][k]) / 2), t: (times[i - 1] + times[i]) / 2, kmh });
    const level = kmh != null ? limits.filter(x => shownSpeed(kmh, v) > x).length : runs.at(-1)?.level ?? 0;
    if (runs.at(-1)?.level !== level) runs.push({ level, pts: [pts[i - 1]] });
    runs.at(-1).pts.push(pts[i]);
  }
  const points = sections.flat();
  return points.length < 2 ? null : { measured, sections: sections.filter(x => x.length), runs, points, max: Math.max(...points.map(p => p.kmh)) };
}

function speedLegend(v) {
  const limits = SPEED_LIMITS[dist(v)] || SPEED_LIMITS.km, c = L.control({ position: 'bottomleft' });
  c.onAdd = () => {
    const el = L.DomUtil.create('div', 'speed-legend');
    el.innerHTML = speedUnit(v) + [`bis ${limits[0]}`, ...limits.slice(1), `über ${limits.at(-1)}`].map((t, i) => `<span><i style="background:${SPEED_COLORS[i]}"></i>${t}</span>`).join('');
    return el;
  };
  return c;
}

/** Verlauf unter der Karte: Zeigen, Antippen oder Pfeiltasten wählen einen Punkt, den auch die Karte markiert. */
function drawSpeed(box, map, speed, t, v) {
  const { points, sections } = speed, from = points[0].t, span = Math.max(1, points.at(-1).t - from);
  const top = Math.max(10, shownSpeed(speed.max, v)), every = top > 60 ? 50 : 20, H = 120, LEFT = 34, BOTTOM = H - 20;
  const drive = (t.endTime - t.startTime - t.pauseMs) / 3600000, km = Math.max(0, t.endKm - t.startKm);
  const marker = L.circleMarker(points[0].at, { radius: 8, color: '#1b1b1f', weight: 3, fillColor: '#fff', fillOpacity: 1, interactive: false });
  let chosen = null;
  box.hidden = false;
  box.innerHTML = `<div class="speed-head"><div class="speed-now muted">Verlauf antippen</div><div class="muted">${speed.measured ? `Höchstwert ${top} ${speedUnit(v)}` : 'Aus Strecke und Zeit berechnet'}${
    drive > 0 && km ? `<br>Ø ${nf(km / drive)} ${speedUnit(v)}` : ''}</div></div><svg height="${H}" tabindex="0" role="img" aria-label="Geschwindigkeit im Verlauf der Fahrt"></svg>`;
  const chart = box.querySelector('svg'), now = box.querySelector('.speed-now');
  let width = 0;
  const x = ms => LEFT + (width - LEFT - 6) * (ms - from) / span, y = s => BOTTOM - (BOTTOM - 6) * s / (top * 1.05);
  const draw = () => {
    width = chart.clientWidth;
    const grid = [];
    for (let s = 0; s <= top; s += every) grid.push(`<line x1="${LEFT}" x2="${width - 6}" y1="${y(s)}" y2="${y(s)}"/><text x="${LEFT - 7}" y="${y(s) + 4}" text-anchor="end">${s}</text>`);
    const labels = [[0, 'start'], [0.5, 'middle'], [1, 'end']].map(([f, a]) => `<text x="${x(from + span * f)}" y="${H - 3}" text-anchor="${a}">${clock(from + span * f)}</text>`);
    const lines = sections.map(s => `<polyline points="${s.map(p => `${x(p.t).toFixed(1)},${y(shownSpeed(p.kmh, v)).toFixed(1)}`).join(' ')}"/>`);
    const cursor = chosen && `<line class="cursor" x1="${x(chosen.t)}" x2="${x(chosen.t)}" y1="0" y2="${BOTTOM}"/><circle cx="${x(chosen.t)}" cy="${y(shownSpeed(chosen.kmh, v))}" r="5"/>`;
    chart.innerHTML = grid.join('') + labels.join('') + lines.join('') + (cursor || '');
  };
  const choose = p => {
    if (p === chosen) return;
    chosen = p;
    now.className = 'speed-now';
    now.innerHTML = `<b>${shownSpeed(p.kmh, v)} ${speedUnit(v)}</b> <span class="muted">um ${clock(p.t)}</span>`;
    marker.setLatLng(p.at).addTo(map);
    draw();
  };
  const pick = e => {
    const ms = from + (e.clientX - chart.getBoundingClientRect().left - LEFT) / (width - LEFT - 6) * span;
    choose(points.reduce((a, b) => Math.abs(b.t - ms) < Math.abs(a.t - ms) ? b : a));
  };
  chart.addEventListener('pointerdown', pick);
  chart.addEventListener('pointermove', pick);
  chart.addEventListener('keydown', e => {
    const step = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
    if (!step) return;
    e.preventDefault();
    choose(points[Math.min(points.length - 1, Math.max(0, points.indexOf(chosen) + step))]);
  });
  new ResizeObserver(draw).observe(chart);
}

let mapObj = null;
async function showRoute() {
  const el = document.getElementById('map');
  if (!el || !tripSel || !window.L) return;
  const t = S.data.trips.find(x => x.id === tripSel);
  try {
    const { pts, times, speeds } = await loadRoute(S.routeOf[t.id]);
    if (!el.isConnected || t.id !== tripSel) return;
    if (mapObj) mapObj.remove();
    // Klein: Mausrad und Wischen gehören der Seite, sonst bliebe man beim Blättern in der Karte hängen
    const map = mapObj = L.map(el, { scrollWheelZoom: false, dragging: !L.Browser.mobile });
    map.attributionControl.setPrefix(false);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(map);
    const { parts, pauses } = sections(pts, times), line = (p, color, weight) => L.polyline(p, { color, weight, interactive: false }).addTo(map);
    parts.forEach(p => line(p, '#fff', 8));
    const v = vehicle(t.vehicleId), speed = speedAlong(pts, times, speeds, v);
    if (speed) {
      speed.runs.forEach(r => line(r.pts, SPEED_COLORS[r.level], 5));
      speedLegend(v).addTo(map);
      drawSpeed(document.getElementById('speed'), map, speed, t, v);
    } else parts.forEach((p, i) => line(p, ROUTE_COLORS[i % ROUTE_COLORS.length], 5));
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
