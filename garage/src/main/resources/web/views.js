// Ansichten je Fahrzeug: Steckbrief, Betankungen, Service, Fahrtenbuch, Kosten, Dokumente.
'use strict';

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
    (groups ? '' : '<p class="muted">Ölsorte, Reifendruck, Teilenummern, FIN: Über „Bearbeiten“ steht alles griffbereit, Antippen kopiert.</p>');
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
  return `<div class="filter"><input id="q" placeholder="Suchen: Tankstelle, Ort, Notiz …" value="${esc(store.get('q.ref', ''))}"></div><div id="refuels">${refuelTable(v)}</div>`;
}
function refuelTable(v) {
  const per = S.summaries[v.id].stats.perRefuel || {};
  const rows = of(S.data.refuels, v.id);
  const q = (store.get('q.ref', '') || '').toLowerCase();
  const filtered = q ? rows.filter(r => [r.stationBrand, r.stationAddress, r.note, r.fuelType].join(' ').toLowerCase().includes(q)) : rows;
  return table('ref', filtered, [
      ['Datum', r => r.timestamp, r => date(r.timestamp)],
      [dist(v), r => r.odometer, r => nf(r.odometer), 'num'],
      ['Menge', r => r.amount, r => nf(r.amount, 2) + ' ' + amountUnit(v, r.fuelType) + (r.fullTank ? '' : ' <span class="pill">Teil</span>'), 'num'],
      ['Preis', r => r.amount ? r.totalPrice / r.amount : 0, r => r.amount ? nf(r.totalPrice / r.amount, 3) : '–', 'num'],
      ['Betrag', r => r.totalPrice, r => money(r.totalPrice, v), 'num'],
      ['Verbrauch', r => per[r.id] ?? -1, r => consumption(v, r.fuelType, per[r.id]), 'num'],
      ['Kraftstoff', r => r.fuelType, r => esc(r.fuelType)],
      ['Tankstelle', r => r.stationBrand, r => esc(r.stationBrand) + (r.stationAddress ? `<br><span class="muted">${esc(r.stationAddress)}</span>` : '')],
      ...(rows.some(r => receipts(r.attachments).length) ? [receiptColumn] : []),
    ], null, 'refuel');
}

/** Was am Reifen-Eintrag hängt: Reifen und Profil, wie auf der Karte in der App. */
function tireLines(s) {
  const t = Object.entries(parseTread(s.treadDepth)), wheels = s.tireSetId || s.removedTireSetId;
  const list = i => t.filter(([, x]) => x[i] != null).map(([k, x]) => `${k} ${nf(x[i], 1)}`).join(' · ');
  const line = (label, i) => list(i) ? `${label}: ${list(i)} mm` : '';
  return [[s.tireSeason, s.tireBrand, s.tireModel, s.tireSize].filter(Boolean).join(' · '), line(wheels ? 'Profil eingelagert' : 'Profil alt', 0), line(wheels ? 'Profil montiert' : 'Profil', 1)]
    .filter(Boolean).map(x => `<br><span class="muted">${esc(x)}</span>`).join('');
}
const HU_CLASS = { bestanden: 'good', 'geringe Mängel': 'warn', 'erhebliche Mängel': 'over' };
function viewServices(v) {
  return reminderList(v) + '<h2>Service-Historie</h2>' + table('srv', of(S.data.services, v.id), [
    ['Datum', s => s.timestamp, s => date(s.timestamp)],
    [dist(v), s => s.odometer, s => nf(s.odometer), 'num'],
    ['Arbeit', s => s.title, s => esc(s.title) + (s.huResult ? ` <span class="pill ${HU_CLASS[s.huResult] || ''}">${esc(s.huResult)}</span>` : '')
      + (s.oilAmount ? `<br><span class="muted">${nf(s.oilAmount, 2)} ${v.volumeUnit?.startsWith('gal') ? 'gal' : 'l'} Öl</span>` : '') + tireLines(s) + (s.note ? `<br><span class="muted">${esc(s.note)}</span>` : '')],
    receiptColumn,
    ['Kategorie', s => s.category, s => esc(s.category)],
    ['Werkstatt', s => s.workshop, s => esc(s.workshop)],
    ['Kosten', s => s.cost, s => money(s.cost, v), 'num'],
  ], null, 'service');
}

let tripSel = null;
function viewTrips(v) {
  const trips = of(S.data.trips, v.id);
  const km = trips.reduce((a, t) => a + Math.max(0, t.endKm - t.startKm), 0);
  if (!tripSel || !trips.some(t => t.id === tripSel)) tripSel = latestTrips(v).find(t => S.routeOf[t.id])?.id || null;
  return `<p class="muted">${nf(trips.length)} Fahrten · ${nf(km)} ${dist(v)}</p>${gapsCard(v)}
    <div id="map" class="map">${tripSel ? '' : '<div class="empty">Keine aufgezeichnete Strecke.</div>'}</div><div id="speed" class="speed" hidden></div>` +
    table('trip', trips, [
      ['Beginn', t => t.startTime, t => S.routeOf[t.id]
        ? `<a href="#" data-trip="${esc(t.id)}" class="${t.id === tripSel ? 'sel' : ''}">${dateTime(t.startTime)}</a>`
        : `${dateTime(t.startTime)} <span class="muted">· ohne Strecke</span>`],
      ['Strecke', t => t.startPlace + t.endPlace, t => esc(t.startPlace || '–') + ' → ' + esc(t.endPlace || '–')],
      [dist(v), t => t.endKm - t.startKm, t => (t.estimated ? '<span class="muted" title="Aus der GPS-Strecke geschätzt, der Adapter lieferte keinen Stand">≈</span> ' : '') + nf(Math.max(0, t.endKm - t.startKm)), 'num'],
      ['Dauer', t => t.endTime - t.startTime, t => tripDuration(t)],
      ['Fahrer', t => t.driver, t => esc(t.driver)],
    ], null, 'trip');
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
    `<div class="cards">${docs.map((d, n) => `<section class="card"><h3><span class="ic">${svg(SPEC_ICON.doc, 20)}</span><span>${esc(d.title)}${d.date ? `<br><span class="muted" style="font-weight:400">${date(d.date)}</span>` : ''}</span><button type="button" class="link" data-doc="${n}">Bearbeiten</button></h3>
      <div class="pages">${d.pages.map((p, i) => page(p, i, d.pages.length)).join('') || '<span class="muted">Keine Datei hinterlegt.</span>'}</div></section>`).join('')}</div>`;
}
