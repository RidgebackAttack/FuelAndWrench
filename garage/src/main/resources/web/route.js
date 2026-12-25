// Garage – Strecken: Karte im Fahrtenbuch mit Geschwindigkeit, Halten, Pins und Vollbild; Linien für die kleinen Karten.
// Nutzt die Hilfen aus app.js.
'use strict';

/** Streckenfarben je Abschnitt (nach jeder Pause die nächste) und Farben der Pins, wie in der App. */
const ROUTE_COLORS = ['#1a3fb8', '#8e24aa', '#c2185b', '#00838f', '#455a64'];
const PIN = { start: '#1d9e75', end: '#d85a30', pause: '#ba7517', stop: '#1b1b1f' };

/** Linie einer Strecke im Zeichenformat der Google-Polyline. */
function decodePolyline(s) {
  const out = [], last = [0, 0];
  let i = 0;
  while (i < s.length) {
    for (const k of [0, 1]) {
      let value = 0, shift = 0, b;
      do { b = s.charCodeAt(i++) - 63; value |= (b & 0x1f) << shift; shift += 5; } while (b >= 0x20);
      last[k] += value & 1 ? ~(value >> 1) : value >> 1;
    }
    out.push(last.map(x => x / 1e5));
  }
  return out;
}

/** Punkte einer Strecke; Fehler, wenn sie fehlt oder unlesbar ist. */
async function routePoints(name) {
  const r = await fetch(fileUrl('routes', name), { credentials: 'same-origin' });
  if (!r.ok) throw new Error('Strecke fehlt');
  const pts = decodePolyline((await r.text()).trim());
  if (pts.length < 2) throw new Error('Strecke leer');
  return pts;
}

const clock = ms => new Date(ms).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' });
const minutesText = min => min >= 60 ? `${Math.floor(min / 60)} h ${min % 60} min` : `${min} min`;
/** Punkt mit Schild; beim Ziel darunter, damit es bei Rundfahrten den Start nicht verdeckt. */
const pin = (at, kind, label) => L.marker(at, {
  interactive: false, keyboard: false, zIndexOffset: { stop: -100, pause: 0 }[kind] ?? 100,
  icon: L.divIcon({ className: 'pin ' + kind, iconSize: [0, 0], html: `<i style="background:${PIN[kind]}"></i><span style="border-color:${PIN[kind]}">${esc(label)}</span>` }),
});

// ---------------- Geschwindigkeit ----------------
const speedUnit = v => dist(v) === 'mi' ? 'mph' : 'km/h';
const shownSpeed = (kmh, v) => Math.round(dist(v) === 'mi' ? kmh / 1.609344 : kmh);

/** Farberklärung mit den Werten dieser Fahrt. */
function speedLegend(speed, v) {
  const c = L.control({ position: 'bottomleft' });
  c.onAdd = () => {
    const el = L.DomUtil.create('div', 'speed-legend');
    el.innerHTML = `${shownSpeed(speed.low, v)}<i style="background:linear-gradient(90deg,${speed.colors})"></i>${shownSpeed(speed.high, v)} ${speedUnit(v)}${speed.stops.length ? '<b></b>Halt' : ''}`;
    return el;
  };
  return c;
}

/** Strecke nach Geschwindigkeit gefärbt; Halte als dunkle Punkte, ab einer Minute mit Schild, Stop-and-go dunkel umrandet. */
function speedLines(map, speed, line, choose) {
  speed.stops.filter(s => s.stopAndGo).forEach(s => line(s.path, PIN.stop, 10));
  speed.lines.forEach((parts, i) => { if (parts.length) line(parts, speed.colors[i], 5); });
  speed.stops.forEach(s => {
    const at = s.path[s.path.length >> 1], ms = s.to - s.from;
    if (s.stopAndGo || ms >= 57500) pin(at, 'stop', s.text).addTo(map);
    L.circleMarker(at, { radius: ms < 30000 ? 5 : 7, color: '#fff', weight: 2, fillColor: PIN.stop, fillOpacity: 1, bubblingMouseEvents: false }).on('click', () => choose(s)).addTo(map);
  });
}

/** Verlauf unter der Karte: Zeigen, Antippen oder Pfeiltasten wählen einen Punkt, den auch die Karte markiert. Liefert die Auswahl eines Halts. */
function drawSpeed(box, map, speed, t, v) {
  const points = speed.sections.flat(), from = points[0].t, span = Math.max(1, points.at(-1).t - from);
  const top = Math.max(10, shownSpeed(speed.max, v)), every = top > 60 ? 50 : 20, H = 120, LEFT = 34, BOTTOM = H - 20;
  const drive = (t.endTime - t.startTime - t.pauseMs) / 3600000, km = Math.max(0, t.endKm - t.startKm);
  const marker = L.circleMarker(points[0].at, { radius: 8, color: '#1b1b1f', weight: 3, fillColor: '#fff', fillOpacity: 1, interactive: false });
  let chosen = null;
  box.hidden = false;
  box.innerHTML = `<div class="speed-head"><div class="speed-now muted">Verlauf antippen</div><div class="muted">${speed.measured ? `Höchstwert ${top} ${speedUnit(v)}` : 'Aus Strecke und Zeit berechnet'}${
    drive > 0 && km ? `<br>Ø ${nf(km / drive)} ${speedUnit(v)}` : ''}${speed.standing ? '<br>' + esc(speed.standing) : ''}</div></div><svg height="${H}" tabindex="0" role="img" aria-label="Geschwindigkeit im Verlauf der Fahrt"></svg>`;
  const chart = box.querySelector('svg'), now = box.querySelector('.speed-now');
  let width = 0;
  const x = ms => LEFT + (width - LEFT - 6) * (ms - from) / span, y = s => BOTTOM - (BOTTOM - 6) * s / (top * 1.05);
  const draw = () => {
    width = chart.clientWidth;
    const grid = [];
    for (let s = 0; s <= top; s += every) grid.push(`<line x1="${LEFT}" x2="${width - 6}" y1="${y(s)}" y2="${y(s)}"/><text x="${LEFT - 7}" y="${y(s) + 4}" text-anchor="end">${s}</text>`);
    const labels = [[0, 'start'], [0.5, 'middle'], [1, 'end']].map(([f, a]) => `<text x="${x(from + span * f)}" y="${H - 3}" text-anchor="${a}">${clock(from + span * f)}</text>`);
    // Die Höhe bestimmt die Geschwindigkeit und damit die Farbe – wie auf der Karte
    const colors = `<linearGradient id="speed-colors" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="${y(shownSpeed(speed.low, v))}" y2="${y(shownSpeed(speed.high, v))}">${speed.colors.map((c, i, a) => `<stop offset="${i / (a.length - 1)}" stop-color="${c}"/>`).join('')}</linearGradient>`;
    const lines = speed.sections.map(s => `<polyline stroke="url(#speed-colors)" points="${s.map(p => `${x(p.t).toFixed(1)},${y(shownSpeed(p.kmh, v)).toFixed(1)}`).join(' ')}"/>`);
    // Halte als Balken auf der Grundlinie, so lang wie die Standzeit
    const stops = speed.stops.map(s => `<rect x="${x(s.from)}" y="${BOTTOM - 2.5}" width="${Math.max(2, x(s.to) - x(s.from))}" height="5"/>`);
    const cursor = chosen && `<line class="cursor" x1="${x(chosen.t)}" x2="${x(chosen.t)}" y1="0" y2="${BOTTOM}"/><circle cx="${x(chosen.t)}" cy="${y(shownSpeed(chosen.kmh, v))}" r="5"/>`;
    chart.innerHTML = [colors, ...grid, ...labels, ...lines, ...stops, cursor || ''].join('');
  };
  const choose = p => {
    if (p === chosen) return;
    chosen = p;
    const stop = p.kmh ? null : speed.stops.find(s => s.from <= p.t && p.t <= s.to);
    now.className = 'speed-now';
    now.innerHTML = `<b>${stop ? esc(stop.text) : `${shownSpeed(p.kmh, v)} ${speedUnit(v)}`}</b> <span class="muted">um ${clock(stop ? stop.from : p.t)}</span>`;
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
  return stop => choose(points.find(p => p.t === stop.from));
}

let mapObj = null;
async function showRoute() {
  const el = document.getElementById('map');
  if (!el || !tripSel || !window.L) return;
  const t = S.data.trips.find(x => x.id === tripSel);
  try {
    const { parts, pauses, speed } = await api(`/api/web/trips/${encodeURIComponent(t.id)}/track`);
    if (!el.isConnected || t.id !== tripSel) return;
    if (mapObj) mapObj.remove();
    // Klein: Mausrad und Wischen gehören der Seite, sonst bliebe man beim Blättern in der Karte hängen
    const map = mapObj = L.map(el, { scrollWheelZoom: false, dragging: !L.Browser.mobile });
    map.attributionControl.setPrefix(false);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(map);
    const pts = parts.flat(), v = vehicle(t.vehicleId), line = (p, color, weight) => L.polyline(p, { color, weight, interactive: false }).addTo(map);
    parts.forEach(p => line(p, '#fff', 8));
    if (speed) {
      speedLines(map, speed, line, drawSpeed(document.getElementById('speed'), map, speed, t, v));
      speedLegend(speed, v).addTo(map);
    } else parts.forEach((p, i) => line(p, ROUTE_COLORS[i % ROUTE_COLORS.length], 5));
    pauses.forEach(p => pin(p.at, 'pause', 'Pause ' + minutesText(Math.round(p.ms / 60000))).addTo(map));
    pin(pts[0], 'start', 'Start ' + clock(t.startTime)).addTo(map);
    pin(pts.at(-1), 'end', 'Ziel ' + clock(t.endTime)).addTo(map);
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
