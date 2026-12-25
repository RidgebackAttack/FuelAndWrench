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

/** Strecke nach Geschwindigkeit gefärbt; Halte als dunkle Punkte, lange mit Schild, Stop-and-go dunkel umrandet. */
function speedLines(map, speed, line, choose) {
  speed.stops.filter(s => s.stopAndGo).forEach(s => line(s.path, PIN.stop, 10));
  speed.lines.forEach((parts, i) => { if (parts.length) line(parts, speed.colors[i], 5); });
  speed.stops.forEach(s => {
    const at = s.path[s.path.length >> 1];
    if (s.labelled) pin(at, 'stop', s.text).addTo(map);
    L.circleMarker(at, { radius: s.to - s.from < 30000 ? 5 : 7, color: '#fff', weight: 2, fillColor: PIN.stop, fillOpacity: 1, bubblingMouseEvents: false }).on('click', () => choose(s)).addTo(map);
  });
}

/** Runde Hilfslinien für die senkrechte Achse, höchstens [most] über der Null – wie in der App (ChartAxis). */
function chartAxis(min, max, most) {
  const top = Math.max(10, max), step = [5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000].find(s => top <= s * most) || Math.floor(top / most);
  const from = min < 0 ? Math.floor(min / step) * step : 0, to = Math.max(top + 1, Math.round(top * 1.05)), lines = [];
  for (let s = from; s <= to; s += step) lines.push(s);
  return { from, to, lines };
}

/** Wert zum Zeitpunkt t in Abschnitten aus [Zeitpunkt, Wert]; null, wo nicht gemessen wurde. */
function valueAt(sections, t) {
  const part = sections.find(p => p[0][0] <= t && t <= p.at(-1)[0]);
  if (!part) return null;
  const i = part.findIndex(p => p[0] >= t), [tb, b] = part[i];
  if (tb === t) return b;
  const [ta, a] = part[i - 1];
  return Math.round(a + (b - a) * (t - ta) / (tb - ta));
}

/** Stelle der Strecke zum Zeitpunkt t; in einer Pause der nähere Rand. */
function placeAt(sections, t) {
  const part = sections.find(p => p[0].t <= t && t <= p.at(-1).t);
  if (!part) return sections.flatMap(p => [p[0], p.at(-1)]).reduce((a, b) => Math.abs(b.t - t) < Math.abs(a.t - t) ? b : a);
  const i = part.findIndex(p => p.t >= t), b = part[i];
  if (b.t === t) return b;
  const a = part[i - 1], f = (t - a.t) / (b.t - a.t), mid = (x, y) => x + (y - x) * f;
  return { at: [mid(a.at[0], b.at[0]), mid(a.at[1], b.at[1])], t, kmh: Math.round(mid(a.kmh, b.kmh)) };
}

/** Kurven des Verlaufs: Geschwindigkeit in den Farben der Karte ([langsam, schnell]), dazu die Motorwerte der Fahrt. */
function tripCurves(speed, engine, t, v) {
  const drive = (t.endTime - t.startTime - t.pauseMs) / 3600000, km = Math.max(0, t.endKm - t.startKm);
  return [{
    name: 'Tempo', unit: speedUnit(v), colors: [speed.low, speed.high].map(s => shownSpeed(s, v)), sections: speed.sections.map(s => s.map(p => [p.t, shownSpeed(p.kmh, v)])),
    facts: [speed.measured ? `Höchstwert ${shownSpeed(speed.max, v)} ${speedUnit(v)}` : 'Aus Strecke und Zeit berechnet',
      drive > 0 && km ? `Ø ${nf(km / drive)} ${speedUnit(v)}` : '', speed.standing].filter(Boolean),
  }, ...engine];
}

/**
 * Verlauf unter der Karte: Die gewählten Kurven stehen mit eigener Achse untereinander über derselben Zeit, die beiden
 * Temperaturen auf Wunsch in einem gemeinsamen Feld. Zeigen, Antippen
 * oder Pfeiltasten wählen einen Zeitpunkt, den auch die Karte markiert. Liefert die Auswahl eines Halts.
 */
function drawCurves(box, map, speed, curves) {
  const points = speed.sections.flat(), from = points[0].t, span = Math.max(1, points.at(-1).t - from), LEFT = 40, FOOT = 20;
  const marker = L.circleMarker(points[0].at, { radius: 8, color: '#1b1b1f', weight: 3, fillColor: '#fff', fillOpacity: 1, interactive: false });
  const several = curves.length > 1;
  let chosen = null, lanes = [], width = 0, joined = store.get('temperatures', 'joined') === 'joined';
  let shown = curves.filter(c => store.get('curves', []).includes(c.name));
  if (!shown.length) shown = [curves[0]];
  box.hidden = false;
  box.innerHTML = `${several ? `<div class="curves">${curves.map(c => `<button type="button"><span>${esc(c.name)}</span><b>–</b></button>`).join('')}</div>` : ''}
    <div class="speed-line"><div class="speed-now"></div><button type="button" class="link" hidden></button></div><svg tabindex="0" role="img"><g></g><g></g></svg>`;
  const chart = box.querySelector('svg'), [base, cursor] = chart.children, now = box.querySelector('.speed-now'), buttons = [...box.querySelectorAll('.curves button')], join = box.querySelector('.link');
  const x = ms => LEFT + (width - LEFT - 6) * (ms - from) / span;
  /** Platz für die Kennwerte über einem Feld, je Kurve eine Zeile. */
  const factsHeight = set => 12 + 16 * set.length;
  /** Ein Feld für die Kurven [set] mit Kennwerten, Hilfslinien und Halten ab Höhe [top]. */
  const lane = (set, top, height) => {
    const values = set.flatMap(c => c.sections.flat()).map(p => p[1]), bottom = top + factsHeight(set) + height;
    const axis = chartAxis(values.reduce((a, b) => Math.min(a, b)), values.reduce((a, b) => Math.max(a, b)), height > 80 ? 5 : 4);
    const y = s => bottom - (height - 4) * (s - axis.from) / (axis.to - axis.from);
    const grid = axis.lines.map(s => `<line x1="${LEFT}" x2="${width - 6}" y1="${y(s)}" y2="${y(s)}"/><text x="${LEFT - 7}" y="${y(s) + 4}" text-anchor="end">${nf(s)}</text>`);
    // Beide Temperaturen haben dieselbe Einheit: Name und Farbe sagen, welche gemeint ist
    const facts = set.map((c, i) => `${c.tint ? `<circle class="dot ${c.tint}" cx="4" cy="${top + 14 + 16 * i}" r="4"/>` : ''}<text x="${c.tint ? 14 : 0}" y="${top + 18 + 16 * i}">${esc((c.tint ? c.name + ': ' : '') + c.facts.join(' · '))}</text>`);
    // Die Höhe bestimmt die Geschwindigkeit und damit die Farbe – wie auf der Karte
    const gradient = c => c.colors ? `<linearGradient id="speed-colors" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="${y(c.colors[0])}" y2="${y(c.colors[1])}">${speed.colors.map((c, i, a) => `<stop offset="${i / (a.length - 1)}" stop-color="${c}"/>`).join('')}</linearGradient>` : '';
    const lines = c => c.sections.map(s => `<polyline${c.colors ? ' stroke="url(#speed-colors)"' : ` class="${c.tint || ''}"`} points="${s.map(p => `${x(p[0]).toFixed(1)},${y(p[1]).toFixed(1)}`).join(' ')}"/>`);
    // Halte als Balken auf der Grundlinie, so lang wie die Standzeit
    const stops = speed.stops.map(s => `<rect x="${x(s.from)}" y="${bottom - 2.5}" width="${Math.max(2, x(s.to) - x(s.from))}" height="5"/>`);
    return { set, y, bottom, svg: [...facts, ...set.map(gradient), ...grid, ...set.flatMap(lines), ...stops].join('') };
  };
  const draw = () => {
    width = chart.clientWidth;
    const warm = shown.filter(c => c.tint);
    const sets = joined && warm.length > 1 ? [...shown.filter(c => !c.tint).map(c => [c]), warm] : shown.map(c => [c]);
    const height = [100, 76, 62, 52][sets.length - 1], all = sets.reduce((sum, set) => sum + factsHeight(set) + height, FOOT);
    join.hidden = warm.length < 2;
    join.textContent = joined ? 'Temperaturen trennen' : 'Temperaturen vereinen';
    chart.setAttribute('height', all);
    chart.setAttribute('aria-label', shown.map(c => c.name).join(', ') + ' im Verlauf der Fahrt');
    lanes = sets.reduce((done, set) => [...done, lane(set, done.at(-1)?.bottom ?? 0, height)], []);
    const times = [[0, 'start'], [0.5, 'middle'], [1, 'end']].map(([f, a]) => `<text x="${x(from + span * f)}" y="${all - 3}" text-anchor="${a}">${clock(from + span * f)}</text>`);
    base.innerHTML = lanes.map(l => l.svg).join('') + times.join('');
    buttons.forEach((b, i) => b.setAttribute('aria-pressed', shown.includes(curves[i])));
    mark();
    // Die große Karte endet über dem Verlauf
    box.parentElement.style.setProperty('--speed', box.offsetHeight + 'px');
    map.invalidateSize({ animate: false });
  };
  /** Gewählten Zeitpunkt anzeigen: Werte aller Kurven, eine Linie durch die gezeigten. */
  const mark = () => {
    if (!chosen) { now.innerHTML = '<span class="muted">Verlauf antippen</span>'; return; }
    const { t } = chosen, stop = chosen.kmh ? null : speed.stops.find(s => s.from <= t && t <= s.to);
    const values = curves.map(c => valueAt(c.sections, t)), text = curves.map((c, i) => values[i] == null ? '–' : `${nf(values[i])} ${c.unit}`);
    buttons.forEach((b, i) => { b.lastChild.textContent = text[i]; });
    now.innerHTML = `${several ? '' : `<b>${text[0]}</b> `}<span class="muted">um ${clock(t)}${stop ? ' · ' + esc(stop.text) : ''}</span>`;
    cursor.innerHTML = `<line class="cursor" x1="${x(t)}" x2="${x(t)}" y1="${factsHeight(lanes[0].set) - 5}" y2="${lanes.at(-1).bottom}"/>` + lanes.flatMap(l => l.set.map(c => {
      const value = values[curves.indexOf(c)];
      return value == null ? '' : `<circle class="${c.tint || ''}" cx="${x(t)}" cy="${l.y(value)}" r="5"/>`;
    })).join('');
  };
  const choose = p => {
    chosen = p;
    marker.setLatLng(p.at).addTo(map);
    mark();
  };
  const pick = e => {
    const ms = Math.round((e.clientX - chart.getBoundingClientRect().left - LEFT) / (width - LEFT - 6) * span);
    choose(placeAt(speed.sections, from + Math.min(span, Math.max(0, ms))));
  };
  chart.addEventListener('pointerdown', pick);
  chart.addEventListener('pointermove', pick);
  chart.addEventListener('keydown', e => {
    const next = { ArrowLeft: () => points.findLast(p => p.t < chosen?.t), ArrowRight: () => points.find(p => p.t > (chosen?.t ?? 0)) }[e.key];
    if (!next) return;
    e.preventDefault();
    choose(next() || chosen || points[0]);
  });
  // Kurve zu- oder abschalten; eine bleibt immer stehen
  buttons.forEach((b, i) => b.addEventListener('click', () => {
    const next = curves.filter((c, k) => shown.includes(c) !== (k === i));
    if (!next.length) return;
    shown = next;
    store.set('curves', shown.map(c => c.name));
    draw();
  }));
  join.addEventListener('click', () => {
    joined = !joined;
    store.set('temperatures', joined ? 'joined' : 'apart');
    draw();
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
      speedLines(map, speed, line, drawCurves(document.getElementById('speed'), map, speed, tripCurves(speed, engine, t, v)));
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
