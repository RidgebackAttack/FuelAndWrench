// Garage – Import: Datei wählen, Vorschau prüfen, Zeilen übernehmen. Gelesen und verglichen wird auf dem Server.
// Nutzt die Hilfen aus base.js.
'use strict';

const IMPORT_KINDS = { betankungen: 'Betankungen', kosten: 'Kosten', service: 'Service', konto: 'Kontoauszug' };
/** Stand des laufenden Imports; bleibt beim Wechsel der Ansicht erhalten. */
let imp = null;

function viewImport() {
  if (!vehicles().length) return '<div class="card"><p class="muted">Legen Sie zuerst ein Fahrzeug an.</p></div>';
  if (imp?.done) return `<div class="card done"><p><b>${esc(imp.done)}</b></p><div class="actions">
      ${imp.undone ? '' : '<button class="btn" id="impUndo">Rückgängig machen</button>'}<button class="btn primary" id="impNew">Weitere Datei</button></div><p class="err" id="impErr"></p></div>`;
  if (!imp) return `<label class="drop" id="drop"><input type="file" id="impFile" accept=".csv,.txt,.tsv,.xml,.sta,.mt940,.940,.gpx">
      ${svg('M12 15V3m0 0L8 7m4-4l4 4M4 14v7h16v-7', 34)}<b>Datei hierher ziehen oder auswählen</b>
      <span class="muted">Bevor etwas gespeichert wird, sehen Sie jede Zeile.</span></label>
    <div class="cards">
      ${[['Betankungen', 'CSV von Spritmonitor und anderen Tank-Apps.'],
        ['Kosten', 'Kostenexport von Spritmonitor oder eine eigene Tabelle mit Datum, Kostenart und Betrag.'],
        ['Service', 'Tabelle mit Datum und Titel; dazu, wenn vorhanden, Kilometerstand, Kategorie, Kosten, Werkstatt und Notiz.'],
        ['Kontoauszug', 'CSV, CAMT oder MT940 von Bank oder Banking-Programm. Garage sucht heraus, was zum Fahrzeug gehört, und sagt, was noch fehlt. Der Auszug selbst wird nicht gespeichert.'],
        ['Fahrten', 'GPX-Datei mit Uhrzeiten, z. B. aus Dawarich. An längeren Pausen teilt Garage sie in einzelne Fahrten.']]
      .map(([t, d]) => `<section class="card"><h3>${t}</h3><p class="muted">${d}</p></section>`).join('')}</div>`;
  if (imp.gpx) return viewGpx();
  const p = imp.preview;
  return `<div class="card"><div class="imp-head">
      <div><span class="muted">Datei</span><b>${esc(imp.name)}</b></div>
      <label>Art der Datei<select id="impKind">${p?.kind ? '' : '<option value="">Bitte wählen</option>'}${Object.entries(IMPORT_KINDS).map(([k, t]) => `<option value="${k}" ${p?.kind === k ? 'selected' : ''}>${t}</option>`).join('')}</select></label>
      <label>Fahrzeug<select id="impVehicle">${vehicleOptions(imp.vehicle)}</select></label>
      <button class="btn" id="impNew">Andere Datei</button></div>
      ${imp.busy ? '<p class="muted">Wird gelesen …</p>' : ''}${p?.error ? `<p class="err">${esc(p.error)}</p>` : ''}
      ${p?.hints.length ? `<ul class="hints">${p.hints.map(h => `<li>${esc(h)}</li>`).join('')}</ul>` : ''}</div>
    ${p && !p.error ? importCodes(p) + importTable(p) : ''}`;
}
const vehicleOptions = id => vehicles().map(v => `<option value="${esc(v.id)}" ${v.id === id ? 'selected' : ''}>${esc(v.name || 'Fahrzeug')}</option>`).join('');

/** Nummern aus Spritmonitor und fremde Währungen: Vorschlag prüfen, Änderungen rechnet der Server neu. */
function importCodes(p) {
  const codes = p.codes.map(g => `<div><h3>${esc(g.title)}</h3>${g.codes.map(c => `<label>Nummer ${esc(c.raw)} <span class="muted">(${nf(c.count)}×)</span>
      <select data-code="${esc(g.field)}" data-raw="${esc(c.raw)}">${g.options.map(o => `<option value="${esc(o)}" ${o === c.value ? 'selected' : ''}>${esc(o) || 'keine Angabe'}</option>`).join('')}</select></label>`).join('')}</div>`).join('');
  const rates = p.rates.map(r => `<label>1 ${esc(vehicle(imp.vehicle).currency)} in ${esc(r.currency)} <span class="muted">(${nf(r.count)}×)</span>
      <input data-rate="${esc(r.currency)}" inputmode="decimal" value="${r.rate ? String(r.rate).replace('.', ',') : ''}" placeholder="ohne Kurs bleibt der Betrag"></label>`).join('');
  return (codes ? `<div class="card"><p class="muted">Spritmonitor speichert einige Angaben als Nummern. Bitte prüfen Sie, was sie bedeuten.</p><div class="codes">${codes}</div></div>` : '') +
    (rates ? `<div class="card"><p class="muted">Einige Beträge sind in einer anderen Währung. Der ursprüngliche Betrag kommt in die Notiz.</p><div class="codes">${rates}</div></div>` : '');
}

const isFuel = x => x.target === 'refuel';
/** Tankvorgang aus dem Kontoauszug: Menge und Kilometerstand fehlen, also nicht einfach übernehmbar. */
const incomplete = x => isFuel(x) && !x.refuel;
const selectable = x => x.target && !incomplete(x);
function targetSelect(x, i) {
  const group = (kind, title, cats) => `<optgroup label="${title}">${[...new Set([...cats, ...(x.target.startsWith(kind + ':') ? [x.target.slice(kind.length + 1)] : [])])]
    .map(c => `<option value="${kind}:${esc(c)}" ${x.target === `${kind}:${c}` ? 'selected' : ''}>${esc(c)}</option>`).join('')}</optgroup>`;
  return `<select data-target="${i}" aria-label="Zuordnung">${imp.preview.kind === 'konto' || !x.target ? `<option value="">nicht zugeordnet</option>` : ''}
    ${incomplete(x) || x.wasFuel ? `<option value="refuel" ${isFuel(x) ? 'selected' : ''}>Betankung</option>` : ''}${group('expense', 'Kosten', S.options.expenseCategories)}${group('service', 'Service', S.options.serviceCategories)}</select>`;
}
function importTable(p) {
  const bank = p.kind === 'konto', shown = p.items.map((x, i) => [x, i]).filter(([x]) => !bank || imp.all || x.target || x.touched);
  const fuel = p.kind === 'betankungen', other = p.items.length - p.items.filter(x => x.target || x.touched).length;
  const missing = bank ? p.items.filter(x => incomplete(x) && !x.duplicate).length : 0;
  const rows = shown.map(([x, i]) => {
    const v = vehicle(x.vehicleId), on = imp.checked.has(i);
    const state = x.duplicate ? `<span class="tag have">schon da</span><br><span class="muted">${esc(x.duplicate)}</span>`
      : incomplete(x) ? `<button class="btn small" data-add="${i}">Betankung nachtragen</button>` : x.target ? '<span class="tag new">neu</span>' : '';
    return `<tr class="${on ? 'on' : ''}"><td><input type="checkbox" data-check="${i}" aria-label="Übernehmen" ${on ? 'checked' : ''} ${selectable(x) ? '' : 'disabled'}></td>
      <td>${date(x.timestamp)}</td>${fuel ? `<td class="num">${nf(x.odometer)}</td><td class="num">${nf(x.refuel.amount, 2)} ${amountUnit(v, x.refuel.fuelType)}</td><td>${esc(x.refuel.fuelType)}</td>` : ''}
      <td class="what">${esc(x.title) || '–'}${x.note ? `<br><span class="muted">${esc(x.note)}</span>` : ''}</td>
      ${fuel ? '' : `<td>${targetSelect(x, i)}</td>`}${bank && vehicles().length > 1 ? `<td><select data-veh-of="${i}" aria-label="Fahrzeug">${vehicleOptions(x.vehicleId)}</select></td>` : ''}
      <td class="num">${money(x.amount, v)}</td><td>${state}</td></tr>`;
  }).join('');
  const free = shown.filter(([x]) => selectable(x) && !x.duplicate).map(([, i]) => i);
  const sum = [...imp.checked].reduce((a, i) => a + p.items[i].amount, 0), n = imp.checked.size;
  return `${missing ? `<div class="note">${missing === 1 ? 'Eine Tankstellen-Buchung hat' : `${nf(missing)} Tankstellen-Buchungen haben`} keine passende Betankung. Auf dem Auszug fehlen Menge und Kilometerstand, deshalb tragen Sie diese einzeln nach – Datum, Betrag und Tankstelle sind schon ausgefüllt. War es nur ein Kaffee, lassen Sie die Zeile einfach stehen.</div>` : ''}
    ${bank && other ? `<label class="check"><input type="checkbox" id="impAll" ${imp.all ? 'checked' : ''}> Auch die ${nf(other)} übrigen Abbuchungen zeigen</label>` : ''}
    <div class="table-wrap"><table class="imp"><thead><tr><th><input type="checkbox" id="impEvery" aria-label="Alle neuen auswählen" ${free.length && free.every(i => imp.checked.has(i)) ? 'checked' : ''} ${free.length ? '' : 'disabled'}></th>
      <th>Datum</th>${fuel ? `<th class="num">${dist(vehicle(imp.vehicle))}</th><th class="num">Menge</th><th>Kraftstoff</th><th>Tankstelle</th>` : `<th>Bezeichnung</th><th>Zuordnung</th>`}${bank && vehicles().length > 1 ? '<th>Fahrzeug</th>' : ''}<th class="num">Betrag</th><th>Stand</th></tr></thead>
      <tbody>${rows || `<tr><td colspan="9"><div class="empty">${bank ? 'Keine Abbuchung mit Bezug zum Fahrzeug gefunden.' : 'Keine Einträge.'}</div></td></tr>`}</tbody></table></div>
    <div class="imp-foot"><span><b>${nf(n)} ausgewählt</b>${n ? ` · ${money(sum, vehicle(imp.vehicle))}` : ''}</span><span class="err" id="impErr" aria-live="polite"></span>
      <button class="btn primary" id="impSave" ${n ? '' : 'disabled'}>Übernehmen</button></div>`;
}

/** Vorschau (neu) holen. [keep]: eigene Zuordnungen behalten, z. B. nach dem Nachtragen einer Betankung. */
async function loadPreview(keep = false) {
  const mine = imp, old = keep ? mine.preview?.items : null;
  mine.busy = true;
  if (!keep) render();
  let p;
  try {
    p = await post('/api/web/import/preview', { vehicleId: mine.vehicle, kind: mine.kind, zone: Intl.DateTimeFormat().resolvedOptions().timeZone, data: mine.data, codes: mine.codes, rates: mine.rates });
  } catch (e) { p = { kind: mine.kind, error: e.message, items: [], hints: [], codes: [], rates: [] }; }
  if (imp !== mine) return;   // inzwischen eine andere Datei
  mine.busy = false;
  if (old?.length === p.items.length) p.items.forEach((x, i) => { if (old[i].touched) Object.assign(x, { target: old[i].target, vehicleId: old[i].vehicleId, touched: true, wasFuel: old[i].wasFuel }); });
  else mine.checked = new Set(p.items.map((x, i) => selectable(x) && !x.duplicate ? i : -1).filter(i => i >= 0));
  p.items.forEach((x, i) => { if (!selectable(x)) mine.checked.delete(i); });
  mine.preview = p;
  if (route.view === 'import') render();
}

function openImportFile(file) {
  if (!file) return;
  const start = data => {
    imp = { name: file.name, data, kind: '', vehicle: store.get('imp.veh') && vehicle(store.get('imp.veh')) ? store.get('imp.veh') : vehicles()[0].id, codes: {}, rates: {}, checked: new Set(), preview: null, all: false };
    if (/\.gpx$/i.test(file.name)) { Object.assign(imp, { gpx: true, gap: 10 }); return loadGpx(); }
    loadPreview();
  };
  const r = new FileReader();
  r.onload = () => start(String(r.result).split(',')[1] || '');
  r.onerror = () => alert('Die Datei lässt sich nicht lesen.');
  r.readAsDataURL(file);
}

function bindImport() {
  const $ = id => document.getElementById(id), on = (id, ev, f) => $(id)?.addEventListener(ev, f);
  const each = (sel, ev, f) => document.querySelectorAll(sel).forEach(x => x.addEventListener(ev, () => f(x)));
  const fail = e => { $('impErr').textContent = e.message; };
  on('impFile', 'change', e => openImportFile(e.target.files[0]));
  const drop = $('drop');
  if (drop) {
    ['dragenter', 'dragover'].forEach(n => drop.addEventListener(n, e => { e.preventDefault(); drop.classList.add('over'); }));
    drop.addEventListener('dragleave', () => drop.classList.remove('over'));
    drop.addEventListener('drop', e => { e.preventDefault(); drop.classList.remove('over'); openImportFile(e.dataTransfer.files[0]); });
  }
  on('impNew', 'click', () => { imp = null; render(); });
  on('impUndo', 'click', async () => {
    try { const r = await post('/api/web/import/undo'); imp.done = r.message; imp.undone = true; await reload(); } catch (e) { fail(e); }
  });
  if (imp?.gpx) return bindGpx();
  on('impKind', 'change', e => { imp.kind = e.target.value; loadPreview(); });
  on('impVehicle', 'change', e => { imp.vehicle = e.target.value; store.set('imp.veh', imp.vehicle); loadPreview(); });
  each('[data-code]', 'change', x => { (imp.codes[x.dataset.code] ||= {})[x.dataset.raw] = x.value; loadPreview(true); });
  each('[data-rate]', 'change', x => { const n = parseNum(x.value); if (n > 0) imp.rates[x.dataset.rate] = n; else delete imp.rates[x.dataset.rate]; loadPreview(true); });
  on('impAll', 'change', e => { imp.all = e.target.checked; render(); });
  const items = imp?.preview?.items;
  each('[data-check]', 'change', x => { const i = +x.dataset.check; x.checked ? imp.checked.add(i) : imp.checked.delete(i); render(); });
  on('impEvery', 'change', e => {
    const rows = [...document.querySelectorAll('[data-check]')].map(x => +x.dataset.check).filter(i => selectable(items[i]) && !items[i].duplicate);
    rows.forEach(i => e.target.checked ? imp.checked.add(i) : imp.checked.delete(i));
    render();
  });
  each('[data-target]', 'change', x => {
    const i = +x.dataset.target, it = items[i];
    it.wasFuel ||= incomplete(it);
    Object.assign(it, { target: x.value, touched: true });
    selectable(it) ? imp.checked.add(i) : imp.checked.delete(i);
    render();
  });
  each('[data-veh-of]', 'change', x => { Object.assign(items[+x.dataset.vehOf], { vehicleId: x.value, touched: true }); render(); });
  each('[data-add]', 'click', x => {
    const it = items[+x.dataset.add], v = vehicle(it.vehicleId);
    openForm('refuel', null, { vehicleId: v.id, timestamp: it.timestamp + 12 * 3600000, totalPrice: it.amount, stationBrand: it.title, odometer: Math.round(odometerAt(v)(it.timestamp) || 0) }, () => loadPreview(true));
  });
  on('impSave', 'click', async () => {
    $('impSave').disabled = true;
    const chosen = [...imp.checked].sort((a, b) => a - b).map(i => { const { touched, wasFuel, ...x } = items[i]; return x; });
    try { const r = await post('/api/web/import', { items: chosen }); imp = { done: r.message }; await reload(); }
    catch (e) { fail(e); $('impSave').disabled = false; }
  });
}
