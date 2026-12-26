// Garage – Strecken: Karte im Fahrtenbuch mit Geschwindigkeit, Halten, Pins und Vollbild; Linien für die kleinen Karten.
// Nutzt die Hilfen aus base.js.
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

const clock = (ms, seconds) => new Date(ms).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit', second: seconds ? '2-digit' : undefined });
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

/** Blasse Fassung einer Streckenfarbe (#rrggbb), wie in der App. */
const pale = color => '#' + [1, 3, 5].map(i => Math.round(255 - (255 - parseInt(color.slice(i, i + 2), 16)) * 0.28).toString(16).padStart(2, '0')).join('');

/** Stücke der Strecke zwischen zwei Zeitpunkten, nach Farbe geordnet. */
function runsBetween(speed, from, to) {
  const lines = speed.colors.map(() => []);
  for (const { level, path, times } of speed.runs) {
    if (times[0] >= to || times.at(-1) <= from) continue;
    const end = times.findIndex(t => t >= to);
    lines[level].push(path.slice(Math.max(0, times.findLastIndex(t => t <= from)), end < 0 ? undefined : end + 1));
  }
  return lines;
}

/**
 * Strecke nach Geschwindigkeit gefärbt; Halte als dunkle Punkte, lange mit Schild, Stop-and-go dunkel umrandet. Liefert die
 * Funktion, die einen Ausschnitt hervorhebt: Der Rest wird blass; ohne Ausschnitt ist die ganze Strecke kräftig.
 */
function speedLines(map, speed, line, choose) {
  speed.stops.filter(s => s.stopAndGo).forEach(s => line(s.path, PIN.stop, 10));
  const whole = runsBetween(speed, -Infinity, Infinity).map((parts, i) => line(parts, speed.colors[i], 5));
  const section = speed.colors.map(c => line([], c, 5));
  speed.stops.forEach(s => {
    const at = s.path[s.path.length >> 1];
    if (s.labelled) pin(at, 'stop', s.text).addTo(map);
    L.circleMarker(at, { radius: s.to - s.from < 30000 ? 5 : 7, color: '#fff', weight: 2, fillColor: PIN.stop, fillOpacity: 1, bubblingMouseEvents: false }).on('click', () => choose(s)).addTo(map);
  });
  return w => {
    whole.forEach((l, i) => l.setStyle({ color: w ? pale(speed.colors[i]) : speed.colors[i] }));
    const parts = w ? runsBetween(speed, w.from, w.to) : [];
    section.forEach((l, i) => l.setLatLngs(parts[i] || []));
  };
}

/** Kurven des Verlaufs: Geschwindigkeit in den Farben der Karte ([langsam, schnell]), dazu die Motorwerte der Fahrt. */
function tripCurves(speed, engine, t, v) {
  const drive = (t.endTime - t.startTime - t.pauseMs) / 3600000, km = Math.max(0, t.endKm - t.startKm);
  return [{
    key: 'speed', name: 'Tempo', unit: speedUnit(v), divisor: 1, digits: 0, axis: [0, 10], colors: [speed.low, speed.high].map(s => shownSpeed(s, v)), sections: speed.sections.map(s => s.map(p => [p.t, shownSpeed(p.kmh, v)])),
    facts: [speed.measured ? `Höchstwert ${shownSpeed(speed.max, v)} ${speedUnit(v)}` : 'Aus Strecke und Zeit berechnet',
      drive > 0 && km ? `Ø ${nf(km / drive)} ${speedUnit(v)}` : '', speed.standing].filter(Boolean),
  }, ...engine];
}

let mapObj = null;
async function showRoute() {
  const el = document.getElementById('map');
  if (!el || !tripSel || !window.L) return;
  const t = S.data.trips.find(x => x.id === tripSel);
  try {
    const { parts, pauses, speed, engine } = await api(`/api/web/trips/${encodeURIComponent(t.id)}/track`);
    if (!el.isConnected || t.id !== tripSel) return;
    if (mapObj) mapObj.remove();
    // Klein: Mausrad und Wischen gehören der Seite, sonst bliebe man beim Blättern in der Karte hängen
    const map = mapObj = L.map(el, { scrollWheelZoom: false, dragging: !L.Browser.mobile });
    map.attributionControl.setPrefix(false);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(map);
    const pts = parts.flat(), v = vehicle(t.vehicleId), line = (p, color, weight) => L.polyline(p, { color, weight, interactive: false }).addTo(map);
    parts.forEach(p => line(p, '#fff', 8));
    if (speed) {
      let highlight;
      const chart = new CurveChart(document.getElementById('speed'), map, speed, tripCurves(speed, engine, t, v), w => highlight(w));
      highlight = speedLines(map, speed, line, stop => chart.chooseStop(stop));
      speedLegend(speed, v).addTo(map);
    } else parts.forEach((p, i) => line(p, ROUTE_COLORS[i % ROUTE_COLORS.length], 5));
    pauses.forEach(p => pin(p.at, 'pause', 'Pause ' + minutesText(Math.round(p.ms / 60000))).addTo(map));
    pin(pts[0], 'start', 'Start ' + clock(t.startTime)).addTo(map);
    pin(pts.at(-1), 'end', 'Ziel ' + clock(t.endTime)).addTo(map);
    // Ganze Strecke zeigen, auch nachdem die Karte ihre Größe geändert hat – solange niemand selbst gezoomt hat
    let fitted;
    const fit = () => {
      map.fitBounds(L.latLngBounds(pts), el.classList.contains('full') ? LARGE : SMALL);
      fitted = map.getZoom();
    };
    fit();
    map.on('resize', () => { if (map.getZoom() === fitted) fit(); });
    map.on('click', () => { if (!el.classList.contains('full')) enlargeMap(el, map, fit, t); });
  } catch {
    el.innerHTML = '<div class="empty">Strecke nicht lesbar.</div>';
  }
}
/** Rand um die Strecke, damit auch die Schilder ins Bild passen. */
const SMALL = { padding: [50, 45], animate: false };
const LARGE = { paddingTopLeft: [30, 130], paddingBottomRight: [30, 60], animate: false };

/** Karte über das ganze Fenster, mit Mausrad und Wischen; zurück mit ✕, Esc oder der Zurück-Taste. */
function enlargeMap(el, map, fit, t) {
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
    fit();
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
