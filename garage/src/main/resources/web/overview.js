// Garage – Übersicht eines Fahrzeugs: Tacho, Kilometerstand, Termine, Verbrauchskurve, Kosten, letzte Fahrten.
// Nutzt die Hilfen aus base.js; Farben kommen aus app.css.
'use strict';

const DAY = 86400000;
const polar = (cx, cy, r, deg) => { const a = deg * Math.PI / 180; return [(cx + r * Math.cos(a)).toFixed(1), (cy + r * Math.sin(a)).toFixed(1)]; };
const arc = (cx, cy, r, from, to) => `M${polar(cx, cy, r, from)}A${r} ${r} 0 ${to - from > 180 ? 1 : 0} 1 ${polar(cx, cy, r, to)}`;

/** Verbrauch in der eingestellten Schreibweise als Zahl (l/100 km oder km/l). */
const inFormat = (v, per100) => v.consumptionFormat === 'perUnit' ? 100 / per100 : per100;
const formatUnit = (v, fuel = v.defaultFuelType) => consumption(v, fuel, 1).replace(/^\S+ /, '');

/** Verbrauch je Betankung oder Ladung ([charge]), älteste zuerst; wie in der App nach Kraftstoff und Strom getrennt. */
function consumptionPoints(v, charge = v.defaultFuelType === 'Strom') {
  const per = S.summaries[v.id].stats.perRefuel || {};
  return of(S.data.refuels, v.id).filter(r => (r.fuelType === 'Strom') === charge && per[r.id] > 0)
    .sort((a, b) => a.timestamp - b.timestamp).map(r => ({ t: r.timestamp, y: inFormat(v, per[r.id]) }));
}

function dialCard(v) {
  const st = S.summaries[v.id].stats, ys = consumptionPoints(v).map(p => p.y);
  const has = st.avg > 0, avg = has ? inFormat(v, st.avg) : 0;
  // Skala: vom besten bis zum schlechtesten eigenen Wert, auf ganze Zahlen gerundet
  const lo = Math.floor(Math.min(avg, ...ys)), hi = Math.max(lo + 1, Math.ceil(Math.max(avg, ...ys)));
  const at = has ? 180 + 180 * (avg - lo) / (hi - lo) : 180;
  const ticks = Array.from({ length: 9 }, (_, i) => 180 + i * 22.5)
    .map(a => `<path d="M${polar(100, 100, 64, a)}L${polar(100, 100, 58, a)}" stroke="var(--muted)" stroke-width="2"/>`).join('');
  return `<section class="card s4 dial"><h2 class="cap">Ø Verbrauch</h2>
    <svg viewBox="0 0 200 126" aria-hidden="true"><path d="${arc(100, 100, 78, 180, 360)}" stroke="var(--well)" stroke-width="13" fill="none" stroke-linecap="round"/>
      ${has && at > 181 ? `<path d="${arc(100, 100, 78, 180, at)}" stroke="var(--gold)" stroke-width="13" fill="none" stroke-linecap="round"/>` : ''}${ticks}
      <path d="M${polar(100, 100, 5, at - 90)}L${polar(100, 100, 54, at)}L${polar(100, 100, 5, at + 90)}Z" fill="var(--red)"/><circle cx="100" cy="100" r="7" fill="#c3ccd7"/>
      ${has ? `<text x="22" y="122" text-anchor="middle" font-size="12">${lo}</text><text x="178" y="122" text-anchor="middle" font-size="12">${hi}</text>` : ''}</svg>
    <div class="big">${has ? nf(avg, 1) : '–'} <small>${formatUnit(v)}</small></div>
    <div class="muted">${st.last > 0 ? 'zuletzt ' + nf(inFormat(v, st.last), 1) : 'Ab der zweiten Volltankung'}</div></section>`;
}

/** Kilometerstand zu einem Zeitpunkt, zwischen den bekannten Ständen gleichmäßig verteilt. */
function odometerAt(v) {
  const pts = [
    ...of(S.data.refuels, v.id).map(r => [r.timestamp, r.odometer]),
    ...of(S.data.services, v.id).map(s => [s.timestamp, s.odometer]),
    ...of(S.data.trips, v.id).flatMap(t => [[t.startTime, t.startKm], [t.endTime, t.endKm]]),
  ].filter(p => p[1] > 0).sort((a, b) => a[0] - b[0]);
  // Tippfehler und Nachträge: der Stand sinkt nie
  let max = 0;
  const up = pts.filter(p => p[1] >= max && (max = p[1]));
  return t => {
    if (!up.length) return null;
    const i = up.findIndex(p => p[0] >= t);
    if (i < 0) return up[up.length - 1][1];
    if (i === 0) return up[0][1];
    const [a, b] = [up[i - 1], up[i]];
    return a[1] + (b[1] - a[1]) * (t - a[0]) / Math.max(1, b[0] - a[0]);
  };
}

function odometerCard(v) {
  const km = S.summaries[v.id].odometer, at = odometerAt(v), now = Date.now(), d = new Date();
  const months = Array.from({ length: 13 }, (_, i) => {
    const from = new Date(d.getFullYear(), d.getMonth() - 12 + i, 1), to = new Date(d.getFullYear(), d.getMonth() - 11 + i, 1);
    return { name: from.toLocaleDateString('de-DE', { month: 'long', year: 'numeric' }), km: Math.round((at(Math.min(now, to)) ?? 0) - (at(+from) ?? 0)) };
  });
  const max = Math.max(1, ...months.map(m => m.km));
  const bars = months.map((m, i) => { const h = Math.max(2, 46 * m.km / max); return `<rect x="${i * 20 + 2}" y="${50 - h}" width="14" height="${h}" rx="3" fill="var(${i === 12 ? '--gold' : '--bar'})"><title>${m.name}: ${nf(m.km)} ${dist(v)}</title></rect>`; }).join('');
  const recent = Math.round((at(now) ?? 0) - (at(now - 30 * DAY) ?? 0));
  return `<section class="card s4"><h2 class="cap">Kilometerstand</h2>
    <div class="odo" role="img" aria-label="${nf(km)} ${dist(v)}">${[...String(km).padStart(6, '0')].map(x => `<b>${x}</b>`).join('')}</div>
    <p class="muted" style="margin:16px 0 10px">${recent ? `+${nf(recent)} ${dist(v)} in den letzten 30 Tagen` : 'Keine neuen Kilometer in den letzten 30 Tagen'}</p>
    <svg class="chart" viewBox="0 0 260 50" role="img" aria-label="Kilometer je Monat">${bars}</svg></section>`;
}

const daysText = n => Math.abs(n) > 60 ? `${nf(Math.round(Math.abs(n) / 30.44))} Monaten` : `${nf(Math.abs(n))} ${Math.abs(n) === 1 ? 'Tag' : 'Tagen'}`;
/** Restzeit und Reststrecke einer Erinnerung mit Balken; Antippen öffnet sie. */
function reminderRow(v, r) {
  const left = r.overdue ? 'fällig' : [r.remainingKm != null ? `in ${nf(r.remainingKm)} ${dist(v)}` : null, r.remainingDays != null ? `in ${daysText(r.remainingDays)}` : null].filter(Boolean).join(' · ');
  return `<button type="button" class="due${r.overdue ? ' over' : r.warn ? ' warn' : ''}" data-reminder="${esc(r.id)}"><b>${esc(r.title)}</b><span class="muted">${left || '–'}</span><span class="bar"><i style="width:${Math.round(100 * (r.progress ?? 0))}%"></i></span></button>`;
}
const PLUS_REMINDER = '<button type="button" class="link" data-new="reminder">+ Erinnerung</button>';
function reminderCard(v) {
  const rows = S.summaries[v.id].reminders.slice(0, 4).map(r => reminderRow(v, r)).join('');
  return `<section class="card s4"><h2 class="cap split">Nächste Termine ${PLUS_REMINDER}</h2>${rows || '<p class="muted">Keine Erinnerungen.</p>'}</section>`;
}
/** Alle Erinnerungen in der Ansicht „Service“, mit „Erledigt“. */
function reminderList(v) {
  const rows = S.summaries[v.id].reminders.map(r => {
    const expiry = S.data.reminders.find(x => x.id === r.id)?.expiresAt > 0;
    return `<div class="due-row">${reminderRow(v, r)}<button type="button" class="btn" ${expiry ? 'data-reminder' : 'data-done'}="${esc(r.id)}">${expiry ? 'Erneuert' : 'Erledigt'}</button></div>`;
  }).join('');
  return `<section class="card"><h2 class="cap split">Erinnerungen ${PLUS_REMINDER}</h2>${rows || '<p class="muted">Keine Erinnerungen.</p>'}</section>`;
}
function bindReminders(v) {
  document.querySelectorAll('[data-reminder]').forEach(b => b.addEventListener('click', () => openForm('reminder', b.dataset.reminder)));
  document.querySelectorAll('[data-done]').forEach(b => b.addEventListener('click', () => new FormDialog({
    title: `${esc(S.data.reminders.find(r => r.id === b.dataset.done).title)} erledigt?`, submit: 'Erledigt', v, rec: { odometer: odoOf(v) },
    intro: 'Es entsteht ein Service-Eintrag mit dem heutigen Datum. Kosten und Belege können Sie dort nachtragen.',
    fields: [field('odometer', `Kilometerstand (${dist(v)})`, 'int', { req: true, wide: true })],
    save: x => post('/api/web/reminders/done', { id: b.dataset.done, odometer: x.odometer }),
  })));
}

function curveCard(v) {
  const pts = consumptionPoints(v).slice(-24);
  return `<section class="card s8"><h2 class="cap">Verbrauch je Betankung, ${formatUnit(v)}</h2>${pts.length < 2 ? '<p class="muted">Ab zwei berechneten Verbräuchen erscheint hier die Kurve.</p>'
    : curve(pts, 2, `Verbrauch der letzten ${pts.length} Betankungen`)}</section>`;
}
/** Verlauf als Kurve; [pts] = [{ t, y }] in zeitlicher Folge, mindestens zwei; [width] passend zur Breite der Karte. */
function curve(pts, digits, label, width = 620) {
  const end = width - 10;
  const ys = pts.map(p => p.y), span = Math.max(...ys) - Math.min(...ys);
  const step = [0.01, 0.02, 0.05, 0.1, 0.2, 0.5, 1, 2, 5, 10, 20].filter(s => digits > 2 || s >= 0.1).find(s => span / s <= 4) || 50;
  const lo = Math.floor(Math.min(...ys) / step) * step, hi = Math.max(lo + step, Math.ceil(Math.max(...ys) / step) * step);
  const X = i => 38 + i * (end - 38) / (pts.length - 1), Y = y => +(232 - 216 * (y - lo) / (hi - lo)).toFixed(1);
  let grid = '';
  for (let y = lo; y <= hi + step / 2; y += step) grid += `<path d="M38 ${Y(y)}H${end}" stroke="var(--line)"/><text x="30" y="${Y(y) + 4}" text-anchor="end" font-size="11">${nf(y, digits - 1)}</text>`;
  let line = `M${X(0)} ${Y(ys[0])}`;
  for (let i = 1; i < pts.length; i++) { const m = (X(i - 1) + X(i)) / 2; line += `C${m} ${Y(ys[i - 1])} ${m} ${Y(ys[i])} ${X(i)} ${Y(ys[i])}`; }
  // Bei vielen Werten nur die Linie; die Punkte bleiben unsichtbar für die Anzeige beim Zeigen
  const many = pts.length > 40;
  const dots = pts.map((p, i) => `<circle cx="${X(i)}" cy="${Y(p.y)}" r="${many ? 8 : 4.5}" ${many ? 'fill="transparent"' : 'fill="var(--panel)" stroke="var(--gold)" stroke-width="2.5"'}><title>${date(p.t)}: ${nf(p.y, digits)}</title></circle>`).join('');
  return `<svg class="chart" viewBox="0 0 ${width} 256" role="img" aria-label="${esc(label)}">
    <defs><linearGradient id="fade" x2="0" y2="1"><stop stop-color="var(--gold)" stop-opacity=".38"/><stop offset="1" stop-color="var(--gold)" stop-opacity="0"/></linearGradient></defs>
    ${grid}<path d="${line}V232H38Z" fill="url(#fade)"/><path d="${line}" fill="none" stroke="var(--gold)" stroke-width="${many ? 2 : 3}"/>${dots}
    <text x="38" y="252" font-size="11">${date(pts[0].t)}</text><text x="${end}" y="252" text-anchor="end" font-size="11">${date(pts[pts.length - 1].t)}</text></svg>`;
}

function costCard(v) {
  const year = new Date().getFullYear(), cur = v.currency || '€';
  const all = [
    ['Kraftstoff', '--gold', of(S.data.refuels, v.id).map(r => [r.timestamp, r.totalPrice])],
    ['Fixkosten', '--blue', of(S.data.expenses, v.id).map(e => [e.timestamp, e.amount])],
    ['Service', '--red', of(S.data.services, v.id).map(s => [s.timestamp, s.cost])],
  ];
  const sum = list => list.reduce((a, x) => a + x[1], 0);
  const parts = all.map(([name, color, list]) => ({ name, color, x: sum(list.filter(e => new Date(e[0]).getFullYear() === year)) }));
  const total = parts.reduce((a, p) => a + p.x, 0), shown = parts.filter(p => p.x > 0);
  let a = -90;
  const ring = shown.length === 1 ? `<circle cx="60" cy="60" r="48" stroke="var(${shown[0].color})" stroke-width="15" fill="none"/>`
    : shown.map(p => { const w = p.x / total * 360, gap = Math.min(3, w / 4), d = arc(60, 60, 48, a + gap, a + w - gap); a += w; return `<path d="${d}" stroke="var(${p.color})" stroke-width="15" fill="none"/>`; }).join('');
  const per100 = S.summaries[v.id].stats.costPer100;
  return `<section class="card s4"><h2 class="cap">Kosten ${year}</h2><div class="ring">
      <svg viewBox="0 0 120 120" aria-hidden="true">${ring || '<circle cx="60" cy="60" r="48" stroke="var(--well)" stroke-width="15" fill="none"/>'}
        <text x="60" y="64" text-anchor="middle" font-size="19" font-weight="650" style="fill:var(--text)">${nf(total)}</text><text x="60" y="79" text-anchor="middle" font-size="11">${esc(cur)}</text></svg>
      <div class="legend">${parts.map(p => `<div><i style="background:var(${p.color})"></i>${p.name}<b>${nf(p.x)}</b></div>`).join('')}</div></div>
    <div class="foot-line"><span class="muted">Kraftstoff je 100 ${dist(v)}</span><b>${per100 != null ? money(per100, v) : '–'}</b></div>
    <div class="foot-line"><span class="muted">Insgesamt erfasst</span><b>${money(all.reduce((x, p) => x + sum(p[2]), 0), v)}</b></div></section>`;
}

const tripDuration = t => minutesText(Math.max(0, Math.round((t.endTime - t.startTime - t.pauseMs) / 60000)));
const latestTrips = v => of(S.data.trips, v.id).sort((a, b) => b.startTime - a.startTime);
const MINI = { w: 120, h: 80 };   // Größe der Streckenbilder, wie in app.css
function tripsCard(v) {
  const rows = latestTrips(v).slice(0, 4).map(t => `<a class="trip" href="${href(v.id, 'fahrtenbuch')}" data-latest="${esc(t.id)}">
      <svg viewBox="0 0 ${MINI.w} ${MINI.h}" data-mini="${esc(S.routeOf[t.id])}" aria-hidden="true">${S.routeOf[t.id] ? '' : `<text x="${MINI.w / 2}" y="${MINI.h / 2 + 4}" text-anchor="middle" font-size="12">ohne Strecke</text>`}</svg>
      <div><b>${esc(t.startPlace || '–')} → ${esc(t.endPlace || '–')}</b><br><span class="muted">${dateTime(t.startTime)} · <span style="white-space:nowrap">${tripDuration(t)}</span></span></div>
      <b>${nf(Math.max(0, t.endKm - t.startKm))} ${dist(v)}</b></a>`).join('');
  return rows ? `<section class="card s12"><h2 class="cap">Letzte Fahrten <span class="osm">Karten © OpenStreetMap</span></h2>${rows}</section>` : '';
}

/** Lage auf der Weltkarte (Web-Mercator), je 0 bis 1. */
const mercator = ([lat, lon]) => { const r = Math.sin(lat * Math.PI / 180); return [lon / 360 + 0.5, 0.5 - Math.log((1 + r) / (1 - r)) / (4 * Math.PI)]; };

/** Strecke auf der Karte als kleines Bild; Kacheln eine Stufe feiner und halb so groß, damit sie scharf sind. */
function miniMap(points) {
  const { w, h } = MINI, pts = points.filter((_, i) => i % Math.ceil(points.length / 80) === 0 || i === points.length - 1).map(mercator);
  const xs = pts.map(p => p[0]), ys = pts.map(p => p[1]);
  const x0 = Math.min(...xs), x1 = Math.max(...xs), y0 = Math.min(...ys), y1 = Math.max(...ys);
  const fit = Math.min((w - 20) / (x1 - x0 || 1e-9), (h - 20) / (y1 - y0 || 1e-9));
  const zoom = Math.max(1, Math.min(16, Math.floor(Math.log2(fit / 256)))), world = 256 * 2 ** zoom;
  const left = (x0 + x1) / 2 * world - w / 2, top = (y0 + y1) / 2 * world - h / 2;
  let tiles = '';
  for (let x = Math.floor(left / 128); x * 128 < left + w; x++) for (let y = Math.floor(top / 128); y * 128 < top + h; y++) {
    tiles += `<image href="https://tile.openstreetmap.org/${zoom + 1}/${x}/${y}.png" x="${(x * 128 - left).toFixed(1)}" y="${(y * 128 - top).toFixed(1)}" width="128.3" height="128.3"/>`;
  }
  const line = 'M' + pts.map(p => `${(p[0] * world - left).toFixed(1)} ${(p[1] * world - top).toFixed(1)}`).join('L');
  const stroke = (color, width) => `<path d="${line}" stroke="${color}" stroke-width="${width}" fill="none" stroke-linecap="round" stroke-linejoin="round"/>`;
  return tiles + stroke('#fff', 5) + stroke(ROUTE_COLORS[0], 3);
}
/** Streckenbilder nachladen; eine Datei wird nur einmal geholt. */
const miniRoutes = new Map();
function miniRoute(name) {
  if (!miniRoutes.has(name)) miniRoutes.set(name, routePoints(name).then(miniMap).catch(() => ''));
  return miniRoutes.get(name);
}

function viewOverview(v) {
  return `<div class="grid12">${dialCard(v)}${odometerCard(v)}${reminderCard(v)}${curveCard(v)}${costCard(v)}${tripsCard(v)}</div>`;
}
function bindOverview() {
  document.querySelectorAll('[data-mini]').forEach(async s => { if (s.dataset.mini) s.innerHTML = await miniRoute(s.dataset.mini); });
  document.querySelectorAll('[data-latest]').forEach(a => a.addEventListener('click', () => { tripSel = a.dataset.latest; }));
}
