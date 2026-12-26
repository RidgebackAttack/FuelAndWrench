// Garage – Auswertung: Ausgaben als Diagramm mit wählbarem Zeitraum und wählbaren Ausgabenarten, übergreifend für alle
// Fahrzeuge und je Fahrzeug. Je Fahrzeug kommen Jahre, Hochrechnung und Verläufe wie in der App dazu.
// Nutzt die Hilfen aus base.js und overview.js.
'use strict';

/** Ausgabenarten in fester Reihenfolge; jede behält ihre Farbe (--art1 …), auch wenn andere ausgeblendet sind. */
const KINDS = ['Kraftstoff', 'Service', 'Versicherung', 'Steuer', 'Finanzierung', 'Parken', 'Maut', 'Sonstiges'];
const kindColor = k => `var(--art${KINDS.indexOf(k) + 1})`;
const OTHER_HINT = 'Wäsche, Gebühren und alles ohne eigene Farbe';

const PERIODS = [['12', 'Letzte 12 Monate'], ['jahr', 'Dieses Jahr'], ['vorjahr', 'Letztes Jahr'], ['36', 'Letzte 3 Jahre'], ['60', 'Letzte 5 Jahre'], ['alles', 'Gesamter Zeitraum'], ['frei', 'Von – bis']];
const yearOf = t => new Date(t).getFullYear();
const sumOf = (list, f) => list.reduce((a, x) => a + f(x), 0);
const mean = list => sumOf(list, x => x) / list.length;

/** Alle Ausgaben eines Fahrzeugs als { t, kind, x }. */
const spending = v => [
  ...of(S.data.refuels, v.id).map(r => ({ t: r.timestamp, kind: 'Kraftstoff', x: r.totalPrice })),
  ...of(S.data.services, v.id).map(s => ({ t: s.timestamp, kind: 'Service', x: s.cost })),
  ...of(S.data.expenses, v.id).map(e => ({ t: e.timestamp, kind: KINDS.indexOf(e.category) > 1 ? e.category : 'Sonstiges', x: e.amount })),
].filter(e => e.x);

// ---------------- Auswahl ----------------
/** Gespeichert wird, was ausgeblendet ist: Neue Arten und Fahrzeuge erscheinen von selbst. */
const choice = () => ({ period: '12', from: '', to: '', kinds: [], vehicles: [], ...store.get('stats', {}) });
const choose = change => { store.set('stats', { ...choice(), ...change }); drawStats(); };
const toggled = (list, x) => list.includes(x) ? list.filter(y => y !== x) : [...list, x];

/** Zeitraum als [von, bis); [first] = ältester Eintrag. */
function periodOf(c, first, last) {
  const d = new Date(), y = d.getFullYear(), m = d.getMonth();
  const day = (s, plus) => { const [a, b, e] = s.split('-').map(Number); return +new Date(a, b - 1, e + plus); };
  if (c.period === 'jahr') return [+new Date(y, 0, 1), +new Date(y + 1, 0, 1)];
  if (c.period === 'vorjahr') return [+new Date(y - 1, 0, 1), +new Date(y, 0, 1)];
  if (c.period === 'frei') return [c.from ? day(c.from, 0) : first, c.to ? day(c.to, 1) : Math.max(last, Date.now()) + 1];
  if (c.period === 'alles') return [first, Math.max(last, Date.now()) + 1];
  return [+new Date(y, m + 1 - Number(c.period), 1), +new Date(y, m + 1, 1)];
}

const BUCKET = { Monat: 1, Quartal: 3, Jahr: 12 };   // Länge in Monaten
/** Abschnitte für die Säulen: Monate, bei langen Zeiträumen Quartale oder Jahre. */
function buckets(from, to) {
  const a = new Date(from), b = new Date(to - 1);
  const months = (b.getFullYear() - a.getFullYear()) * 12 + b.getMonth() - a.getMonth() + 1;
  const unit = months <= 24 ? 'Monat' : months <= 72 ? 'Quartal' : 'Jahr', step = BUCKET[unit];
  const list = [];
  for (let d = new Date(a.getFullYear(), a.getMonth() - a.getMonth() % step, 1); +d < to; d = new Date(d.getFullYear(), d.getMonth() + step, 1)) {
    const y = d.getFullYear(), q = d.getMonth() / 3 + 1;
    list.push({
      from: +d, to: +new Date(y, d.getMonth() + step, 1), year: y,
      short: unit === 'Monat' ? d.toLocaleDateString('de-DE', { month: 'short' }).slice(0, 3) : unit === 'Quartal' ? `Q${q}` : String(y),
      name: unit === 'Monat' ? d.toLocaleDateString('de-DE', { month: 'long', year: 'numeric' }) : unit === 'Quartal' ? `${q}. Quartal ${y}` : String(y),
    });
  }
  return { unit, months, list };
}

// ---------------- Diagramm ----------------
const niceStep = max => { const p = 10 ** Math.floor(Math.log10(max / 4)); return [1, 2, 2.5, 5, 10].map(f => f * p).find(s => max / s <= 4); };

/** Gestapelte Säulen in der Breite von [box]; Zeigen, Antippen oder Pfeiltasten nennen die Werte einer Säule. */
function drawBars(box, bars, unit, cur) {
  const W = Math.max(280, box.clientWidth), H = 270, left = 52, base = H - 38, top = 12;
  const max = Math.max(...bars.map(b => b.sum));
  if (!(max > 0)) { box.innerHTML = '<p class="empty">Keine Ausgaben in dieser Auswahl.</p>'; return; }
  const step = niceStep(max), hi = Math.ceil(max / step - 1e-9) * step, Y = x => base - (base - top) * x / hi;
  const slot = (W - left) / bars.length, w = Math.min(34, slot * .68), X = i => left + slot * (i + .5);
  let grid = '';
  for (let y = 0; y <= hi + step / 2; y += step) grid += `<path d="M${left} ${Y(y)}H${W}" stroke="var(--line)"/><text x="${left - 8}" y="${Y(y) + 4}" text-anchor="end">${nf(y, step % 1 ? 1 : 0)}</text>`;
  const every = Math.ceil((unit === 'Jahr' ? 40 : 32) / slot);
  const body = bars.map((b, i) => {
    let y0 = 0;
    const shown = b.parts.filter(p => p.x > 0);
    const rects = shown.map((p, n) => {
      const bottom = Y(y0) - (n ? 2 : 0), y = Y(y0 += p.x), h = Math.max(1, bottom - y), r = n === shown.length - 1 ? Math.min(4, h, w / 2) : 0;
      return `<path d="M${X(i) - w / 2} ${bottom}V${bottom - h + r}q0 ${-r} ${r} ${-r}h${w - 2 * r}q${r} 0 ${r} ${r}V${bottom}Z" fill="${kindColor(p.kind)}"/>`;
    }).join('');
    const label = i % every ? '' : `<text x="${X(i)}" y="${base + 16}" text-anchor="middle">${b.short}</text>`;
    const year = unit !== 'Jahr' && (!i || bars[i - 1].year !== b.year) ? `<text x="${X(i) - w / 2}" y="${base + 32}" class="yr">${b.year}</text>` : '';
    return `<g data-bar="${i}"><rect x="${left + slot * i}" y="${top}" width="${slot}" height="${base - top}" class="hit"/>${rects}${label}${year}</g>`;
  }).join('');
  box.innerHTML = `<svg width="${W}" height="${H}" tabindex="0" role="img" aria-label="Ausgaben je ${unit}, höchster Wert ${nf(max)} ${esc(cur)}. Mit den Pfeiltasten durch die Säulen.">${grid}${body}</svg><div class="tip" role="status" hidden></div>`;
  const tip = box.querySelector('.tip'), groups = [...box.querySelectorAll('[data-bar]')];
  let at = -1;
  const show = i => {
    at = i;
    groups.forEach((g, n) => g.classList.toggle('on', n === i));
    tip.hidden = i < 0;
    if (i < 0) return;
    const b = bars[i];
    tip.innerHTML = `<span class="muted">${b.name}</span><b class="sum">${nf(b.sum, 2)} ${esc(cur)}</b>${b.parts.filter(p => p.x).map(p => `<div><i style="background:${kindColor(p.kind)}"></i>${p.kind}<b>${nf(p.x, 2)}</b></div>`).join('')}`;
    // Neben die Säule, damit sie sichtbar bleibt; am rechten Rand links davon
    const right = X(i) + slot / 2 + 6, need = tip.offsetWidth;
    tip.style.left = (right + need <= W ? right : Math.max(0, X(i) - slot / 2 - 6 - need)) + 'px';
  };
  groups.forEach((g, i) => { g.addEventListener('pointerenter', () => show(i)); g.addEventListener('click', () => show(i)); });
  const svgEl = box.querySelector('svg');
  svgEl.addEventListener('pointerleave', () => show(-1));
  svgEl.addEventListener('blur', () => show(-1));
  svgEl.addEventListener('keydown', e => {
    const d = { ArrowRight: 1, ArrowLeft: -1 }[e.key];
    if (d) { e.preventDefault(); show(Math.max(0, Math.min(bars.length - 1, at < 0 && d < 0 ? bars.length - 1 : at + d))); }
  });
}

const statsScope = () => route.v ? [vehicle(route.v)] : vehicles();
/** Zeitraum in einer Zeile über allem, was sich danach richtet; übergreifend dazu die Fahrzeuge. */
function statsFilter(c, vs) {
  const chip = v => `<label class="chip"><input type="checkbox" data-pick="vehicles" value="${esc(v.id)}" ${c.vehicles.includes(v.id) ? '' : 'checked'}>${esc(v.name || 'Fahrzeug')}</label>`;
  const day = (k, name) => `<label>${name}<input type="date" data-day="${k}" value="${esc(c[k])}"></label>`;
  return `<div class="stats-filter"><label>Zeitraum<select id="period">${PERIODS.map(([k, t]) => `<option value="${k}" ${k === c.period ? 'selected' : ''}>${t}</option>`).join('')}</select></label>
    ${c.period === 'frei' ? day('from', 'Von') + day('to', 'Bis') : ''}${!route.v && vs.length > 1 ? `<div class="chips" role="group" aria-label="Fahrzeuge">${vs.map(chip).join('')}</div>` : ''}</div>`;
}

/** Diagramm, Auswahl der Ausgabenarten und alles, was dem Zeitraum folgt; Zeichnen erst mit bekannter Breite. */
function drawStats() {
  const root = document.getElementById('stats');
  if (!root) return;
  const c = choice(), scope = statsScope(), picked = route.v ? scope : scope.filter(v => !c.vehicles.includes(v.id));
  const all = picked.flatMap(spending), times = scope.flatMap(spending).map(e => e.t);
  const now = Date.now(), [from, to] = periodOf(c, Math.min(now, ...times), Math.max(0, ...times));
  const focus = document.activeElement?.closest('#stats') && document.activeElement;
  const back = focus && (focus.id ? '#' + focus.id : focus.dataset.day ? `[data-day="${focus.dataset.day}"]` : focus.dataset.pick ? `[data-pick="${focus.dataset.pick}"][value="${CSS.escape(focus.value)}"]` : null);
  if (from >= to) root.innerHTML = statsFilter(c, scope) + '<div class="note">Das Ende des Zeitraums liegt vor dem Anfang.</div>';
  else {
    const inside = e => e.t >= from && e.t < to, b = buckets(from, to);
    // Beträge verschiedener Währungen nicht zusammenzählen: je Währung ein eigenes Diagramm
    const curs = [...new Set((picked.length ? picked : scope).map(v => v.currency || '€'))];
    const present = KINDS.filter(k => all.some(e => e.kind === k)), on = present.filter(k => !c.kinds.includes(k));
    const total = k => curs.length === 1 ? `<b>${nf(sumOf(all.filter(e => e.kind === k && inside(e)), e => e.x))} ${esc(curs[0])}</b>` : '';
    const chips = present.map(k => `<label class="chip kind"${k === 'Sonstiges' ? ` title="${OTHER_HINT}"` : ''}><input type="checkbox" data-pick="kinds" value="${k}" ${on.includes(k) ? 'checked' : ''}><i style="background:${kindColor(k)}"></i>${k}${total(k)}</label>`).join('');
    const charts = curs.map(cur => {
      const list = picked.filter(v => (v.currency || '€') === cur).flatMap(spending).filter(e => inside(e) && on.includes(e.kind));
      const bars = b.list.map(x => {
        const mine = list.filter(e => e.t >= x.from && e.t < x.to);
        return { ...x, sum: sumOf(mine, e => e.x), parts: on.map(kind => ({ kind, x: sumOf(mine.filter(e => e.kind === kind), e => e.x) })) };
      });
      const months = buckets(from, Math.min(to, Math.max(now, ...list.map(e => e.t)) + 1)).months;
      return { cur, bars, sum: sumOf(list, e => e.x), months: Math.max(1, months) };
    });
    root.innerHTML = statsFilter(c, scope) + `<section class="card spend">
      ${charts.map((x, i) => `<div class="spend-head"><h2 class="cap">Ausgaben je ${b.unit}</h2><div class="big">${nf(x.sum)} <small>${esc(x.cur)}</small></div><span class="muted">Ø ${nf(x.sum / x.months)} ${esc(x.cur)} im Monat</span></div><div class="bars" data-chart="${i}"></div>`).join('')}
      <div class="chips" role="group" aria-label="Ausgabenarten">${chips}</div></section>`
      + (route.v ? `<div class="grid12">${trendCards(scope[0], from, to)}</div>` : '');
    const draw = () => root.querySelectorAll('[data-chart]').forEach(el => drawBars(el, charts[el.dataset.chart].bars, b.unit, charts[el.dataset.chart].cur));
    draw();
    statsRedraw = draw;
  }
  root.querySelector('#period').addEventListener('change', e => choose({ period: e.target.value }));
  root.querySelectorAll('[data-day]').forEach(x => x.addEventListener('change', () => choose({ [x.dataset.day]: x.value })));
  root.querySelectorAll('[data-pick]').forEach(x => x.addEventListener('change', () => choose({ [x.dataset.pick]: toggled(choice()[x.dataset.pick], x.value) })));
  if (back) root.querySelector(back)?.focus();
}
let statsRedraw = null;
let statsWidth = 0;
window.addEventListener('resize', () => {
  const w = document.getElementById('stats')?.clientWidth;
  if (w && w !== statsWidth) { statsWidth = w; statsRedraw?.(); }
});

// ---------------- Übergreifend ----------------
function viewStats() {
  if (!vehicles().some(v => spending(v).length)) return '<div class="table-wrap"><div class="empty">Noch keine Daten.</div></div>';
  const years = [...new Set(vehicles().flatMap(spending).map(e => yearOf(e.t)))].sort((a, b) => b - a);
  return '<div id="stats"></div>' + years.map(y => {
    const rows = vehicles().map(v => ({ v, ...yearCosts(v, y) })).filter(r => r.any);
    return `<h2>${y}</h2>` + table('y' + y, rows, [
      ['Fahrzeug', r => r.v.name, r => esc(r.v.name)],
      ['Kraftstoff', r => r.fuel, r => money(r.fuel, r.v), 'num'],
      ['Service', r => r.service, r => money(r.service, r.v), 'num'],
      ['Sonstiges', r => r.other, r => money(r.other, r.v), 'num'],
      ['Summe', r => r.sum, r => `<b>${money(r.sum, r.v)}</b>`, 'num'],
    ], { i: 4, dir: -1 });
  }).join('');
}
function yearCosts(v, y) {
  const list = spending(v).filter(e => yearOf(e.t) === y), part = f => sumOf(list.filter(f), e => e.x);
  const fuel = part(e => e.kind === 'Kraftstoff'), service = part(e => e.kind === 'Service'), sum = part(() => true);
  return { any: list.length > 0, fuel, service, other: sum - fuel - service, sum };
}

// ---------------- Je Fahrzeug ----------------
const electric = r => r.fuelType === 'Strom';
const unitPrice = r => r.totalPrice / r.amount;
const priced = r => r.amount > 0 && r.totalPrice > 0;
const line = (name, value) => `<div class="foot-line"><span class="muted">${name}</span><b>${value}</b></div>`;

function viewVehicleStats(v) {
  const entries = [...of(S.data.refuels, v.id), ...of(S.data.services, v.id), ...of(S.data.expenses, v.id)];
  if (!entries.length) return '<div class="table-wrap"><div class="empty">Noch keine Daten.</div></div>';
  const years = [...new Set(entries.map(e => yearOf(e.timestamp)))].sort((a, b) => b - a);
  return `<div id="stats"></div><div class="grid12 below">${forecastCard(v)}${totalCard(v, Math.min(...entries.map(e => e.timestamp)))}${breakdownCards(v)}</div>
    <h2>Jahre</h2>${years.map(y => yearCard(v, y)).join('')}`;
}

function forecastCard(v) {
  const f = S.summaries[v.id].analysis.forecast, year = new Date().getFullYear();
  if (!f) return '';
  const diff = f.projected != null && f.previousTotal ? (f.projected / f.previousTotal - 1) * 100 : null;
  return `<section class="card s6"><h2 class="cap" title="Kraftstoff wird hochgerechnet, Service und Sonstiges werden für den Rest des Jahres aus dem Vorjahr ergänzt.">Hochrechnung ${year}</h2>
    ${f.projected != null ? `<div class="big">${nf(f.projected)} <small>${esc(v.currency || '€')}</small></div>` : '<p class="muted">Für eine Hochrechnung ist es noch zu früh im Jahr.</p>'}
    ${line('Bisher', money(f.soFar, v))}
    ${f.previousTotal ? line(`${year - 1}`, money(f.previousTotal, v) + (diff != null ? ` (${diff >= 0 ? '+' : '−'}${nf(Math.abs(diff))} %)` : '')) : ''}
    ${f.perKm != null ? line(`Je ${dist(v)} in diesem Jahr`, `${nf(f.perKm, 3)} ${esc(v.currency || '€')}`) : ''}
    ${f.previousPerKm != null ? line(`Je ${dist(v)} im Vorjahr`, `${nf(f.previousPerKm, 3)} ${esc(v.currency || '€')}`) : ''}</section>`;
}
function totalCard(v, first) {
  const total = sumOf(spending(v), e => e.x), km = sumOf(Object.values(S.summaries[v.id].analysis.distances), x => x);
  const months = Math.max(1, (Date.now() - first) / (30.44 * DAY)), cur = esc(v.currency || '€');
  return `<section class="card s6"><h2 class="cap">Gesamtkosten seit ${date(first)}</h2><div class="big">${nf(total)} <small>${cur}</small></div>
    ${km ? line(`Je ${dist(v)}`, `${nf(total / km, 3)} ${cur}`) + line(`Je 100 ${dist(v)}`, `${nf(total / km * 100, 2)} ${cur}`) : ''}${line('Je Monat', `${nf(total / months)} ${cur}`)}</section>`;
}

/** Verläufe im gewählten Zeitraum: Verbrauch und Preis, Kraftstoff und Strom getrennt. */
function trendCards(v, from, to) {
  const inside = p => p.t >= from && p.t < to, cur = v.currency || '€';
  const fuel = v.defaultFuelType === 'Strom' ? 'Super E10' : v.defaultFuelType;
  const cards = [];
  for (const [charge, type] of [[false, fuel], [true, 'Strom']]) {
    const use = consumptionPoints(v, charge).filter(inside);
    if (use.length > 1) cards.push(['Verbrauch, ' + formatUnit(v, type), use, 2]);
    const price = of(S.data.refuels, v.id).filter(r => electric(r) === charge && priced(r)).sort((a, b) => a.timestamp - b.timestamp).map(r => ({ t: r.timestamp, y: unitPrice(r) })).filter(inside);
    if (price.length > 1) cards.push([`Preis, ${cur}/${amountUnit(v, type)}`, price, 3]);
  }
  return cards.map(([title, pts, digits]) => `<section class="card s6"><h2 class="cap">${esc(title)}</h2>${curve(pts, digits, title, 440)}</section>`).join('');
}

/** Vergleiche über alle Einträge: Reifen, Strecke, Fahrstil, Ladeorte, Öl. */
function breakdownCards(v) {
  const refuels = of(S.data.refuels, v.id), { stats, analysis } = S.summaries[v.id];
  const card = (title, rows) => `<section class="card s4"><h2 class="cap">${title}</h2>${rows.join('')}</section>`;
  const groups = (list, key) => Object.entries(Object.groupBy(list.filter(r => r[key]), r => r[key]));
  const used = refuels.filter(r => electric(r) === (v.defaultFuelType === 'Strom') && stats.perRefuel[r.id]);
  const out = [['Verbrauch nach Reifen', 'tireType'], ['Verbrauch nach Strecke', 'routeType'], ['Verbrauch nach Fahrstil', 'drivingStyle']].map(([title, key]) => {
    const rows = groups(used, key).map(([k, l]) => ({ k, n: l.length, x: mean(l.map(r => stats.perRefuel[r.id])) })).sort((a, b) => a.x - b.x);
    if (rows.length < 2) return '';
    return card(title, rows.map(r => { const more = (r.x / rows[0].x - 1) * 100; return line(`${esc(r.k)} (${r.n}×)${more > .5 ? ` · +${nf(more, 1)}\u00a0%` : ''}`, consumption(v, v.defaultFuelType, r.x)); }));
  });
  const charges = refuels.filter(r => electric(r) && r.amount > 0).map(r => ({ ...r, place: r.chargeLocation || 'Ohne Angabe' })), kwh = sumOf(charges, r => r.amount);
  const places = groups(charges, 'place').map(([k, l]) => ({ k, x: sumOf(l, r => r.amount), cost: sumOf(l, r => r.totalPrice) })).sort((a, b) => b.x - a.x);
  if (places.length > 1) out.push(card('Geladen nach Ort', places.map(p => line(esc(p.k), `${nf(p.x / kwh * 100)} % · ${nf(p.cost / p.x, 2)} ${esc(v.currency || '€')}/kWh`))));
  const oil = amountUnit(v, 'Diesel');
  if (analysis.oil.length) out.push(card('Öl nachgefüllt', analysis.oil.map(y => line(`${y.year} · ${nf(y.amount, 2)} ${oil} (${y.count}×)`, y.per1000 != null ? `${nf(y.per1000, 2)} ${oil}/1000 ${dist(v)}` : '–'))));
  return out.join('');
}

const openYears = new Set();   // aufgeklappte Jahre bleiben beim Auffrischen offen
function yearCard(v, y) {
  const key = `${v.id}/${y}`, c = yearCosts(v, y), km = sumOf(yearRefuels(v, y), r => S.summaries[v.id].analysis.distances[r.id] || 0);
  const parts = [`Kraftstoff ${nf(c.fuel)}`, `Service ${nf(c.service)}`, c.other > 0 && `Sonstiges ${nf(c.other)}`, km && `${nf(km)} ${dist(v)}`, km && `${money(c.sum / km * 100, v)} je 100 ${dist(v)}`];
  return `<details class="card year" data-year="${esc(key)}" ${openYears.has(key) ? 'open' : ''}><summary><b>${y}</b><span class="muted">${parts.filter(Boolean).join(' · ')}</span><b class="sum">${money(c.sum, v)}</b></summary>${yearDetails(v, y, c, km)}</details>`;
}
const yearRefuels = (v, y) => of(S.data.refuels, v.id).filter(r => yearOf(r.timestamp) === y);

/** Aufgeklapptes Jahr: Kennzahlen, Monate, Service-Einträge und sonstige Kosten nach Kategorie. */
function yearDetails(v, y, c, km) {
  const { stats, analysis } = S.summaries[v.id], cur = esc(v.currency || '€'), unit = amountUnit(v, v.defaultFuelType);
  const inYear = list => of(list, v.id).filter(e => yearOf(e.timestamp) === y).sort((a, b) => a.timestamp - b.timestamp);
  const refuels = yearRefuels(v, y), services = inYear(S.data.services), expenses = inYear(S.data.expenses);
  const main = refuels.filter(r => electric(r) === (v.defaultFuelType === 'Strom')), paid = main.filter(priced).sort((a, b) => unitPrice(a) - unitPrice(b));
  const avg = list => { const per = list.map(r => stats.perRefuel[r.id]).filter(Boolean); return per.length ? mean(per) : null; };
  const d = new Date(), months = y === d.getFullYear() ? d.getMonth() + 1 : 12, price = r => `${nf(unitPrice(r), 3)} ${cur} · ${date(r.timestamp)}`;
  const facts = [
    km && ['Strecke', `${nf(km)} ${dist(v)}`], ['Betankungen', refuels.length],
    main.length && [v.defaultFuelType === 'Strom' ? 'Geladen' : 'Getankt', `${nf(sumOf(main, r => r.amount), 1)} ${unit}`],
    avg(main) && ['Ø Verbrauch', consumption(v, v.defaultFuelType, avg(main))],
    paid.length && [`Ø Preis je ${unit}`, `${nf(sumOf(paid, r => r.totalPrice) / sumOf(paid, r => r.amount), 3)} ${cur}`],
    paid.length && ['Günstigster Preis', price(paid[0])], paid.length && ['Teuerster Preis', price(paid.at(-1))],
    ['Kosten je Monat', `${nf(c.sum / months)} ${cur}`],
  ].filter(Boolean).map(f => line(...f)).join('');
  const rows = Array.from({ length: 12 }, (_, m) => {
    const here = e => new Date(e.timestamp).getMonth() === m, r = refuels.filter(here), own = main.filter(here);
    const cost = sumOf(r, x => x.totalPrice) + sumOf(services.filter(here), x => x.cost) + sumOf(expenses.filter(here), x => x.amount);
    return { m, any: r.length || cost, km: sumOf(r, x => analysis.distances[x.id] || 0), amount: sumOf(own, x => x.amount), cost, use: avg(own) };
  }).filter(r => r.any);
  const byMonth = table('m' + v.id + y, rows, [
    ['Monat', r => r.m, r => new Date(y, r.m, 1).toLocaleDateString('de-DE', { month: 'long' })],
    [`Strecke (${dist(v)})`, r => r.km, r => r.km ? nf(r.km) : '–', 'num'],
    [`Menge (${unit})`, r => r.amount, r => r.amount ? nf(r.amount) : '–', 'num'],
    [`Kosten (${cur})`, r => r.cost, r => nf(r.cost), 'num'],
    ['Verbrauch', r => r.use || 0, r => r.use ? consumption(v, v.defaultFuelType, r.use) : '–', 'num'],
  ], { i: 0, dir: 1 });
  const kinds = Object.entries(Object.groupBy(expenses, e => e.category || 'Sonstiges')).map(([k, l]) => [k, sumOf(l, e => e.amount)]).sort((a, b) => b[1] - a[1]);
  const block = (title, list) => list.length ? `<div><h3>${title}</h3>${list.join('')}</div>` : '';
  return `<div class="year-body"><div class="year-facts">${block('Kennzahlen', [facts])}${block('Service', services.map(s => line(`${date(s.timestamp)} · ${esc(s.title)}`, money(s.cost, v))))}${block('Sonstige Kosten', kinds.map(([k, x]) => line(esc(k), money(x, v))))}</div>${rows.length ? byMonth : ''}</div>`;
}

function bindStats() {
  drawStats();
  document.querySelectorAll('[data-year]').forEach(x => x.addEventListener('toggle', () => openYears[x.open ? 'add' : 'delete'](x.dataset.year)));
}
