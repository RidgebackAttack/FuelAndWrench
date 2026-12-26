// Garage – Ansicht „Reifen“: Radsätze mit Status, Laufleistung und Profil (Rechnung vom Server), Wechsel, Messung, Erneuern.
'use strict';

const setView = (v, id) => S.summaries[v.id].tires.find(t => t.id === id);
const atLeast = (km, open, v) => `${open ? 'mind. ' : ''}${nf(km)} ${dist(v)}`;

/** Profil einer Achse: Balken von der Grenze bis zum Neuzustand (8 mm), darüber die Werte je Rad. */
function treadCell(a, limit) {
  const vals = Object.values(a.tread);
  if (!vals.length) return '<span class="muted">–</span>';
  const min = Math.min(...vals), state = min <= limit ? 'over' : min <= limit + 1 ? 'warn' : '';
  return `<div class="tread ${state}"><b>${vals.map(x => nf(x, 1)).join(' · ')} mm</b><span class="bar"><i style="width:${Math.min(100, Math.round(100 * min / 8))}%"></i></span>
    ${a.source ? `<span class="muted">${esc(a.source)} ${date(a.sourceDate)}</span>` : ''}</div>`;
}

function remainingLine(t, v) {
  const text = km => km <= 0 ? 'erreicht' : `noch ca. ${nf(Math.max(500, Math.round(km / 500) * 500))} ${dist(v)}`;
  const f = t.front.remainingKm, r = t.rear.remainingKm, limit = `Bis ${nf(t.limit)} mm: `;
  const line = f != null && r != null && (t.renewed || Math.abs(f - r) >= 3000) ? `${limit}vorne ${text(f)} · hinten ${text(r)}` : t.remainingKm != null ? limit + text(t.remainingKm) : '';
  return line ? `<p class="${[f, r, t.remainingKm].some(x => x != null && x <= 0) ? 'err' : ''}">${line}</p>` : '';
}

function tireCard(v, s) {
  const t = setView(v, s.id), moto = v.vehicleType === 'Motorrad', name = (b, m) => [b, m].filter(Boolean).join(' ');
  const f = name(s.brandFront, s.modelFront), r = name(s.brandRear, s.modelRear), same = f === r && s.sizeFront === s.sizeRear;
  const axle = (label, tire, size, a) => `<tr><th scope="row">${label}${same ? '' : `<span class="muted">${esc(tire) || '–'}<br>${esc(size)}</span>`}</th>
    <td class="${a.ageLevel === 2 ? 'err' : a.ageLevel ? 'warn' : ''}">${a.age == null ? '–' : nf(a.age, 1) + ' J.'}</td>
    <td>${t.stints.length || t.renewed ? atLeast(a.km, a.incomplete, v) : '–'}</td><td>${treadCell(a, t.limit)}</td></tr>`;
  const per = dist(v) === 'mi' ? 3000 : 5000, wear = x => nf(x * per / 1000, 1) + ' mm';
  const wearText = t.renewed ? [t.front.wear != null && 'vorne ca. ' + wear(t.front.wear), t.rear.wear != null && 'hinten ca. ' + wear(t.rear.wear)].filter(Boolean).join(' · ') : t.wear != null ? 'ca. ' + wear(t.wear) : '';
  const age = Math.max(t.front.ageLevel, t.rear.ageLevel);
  const stints = [...t.stints].reverse().map(x => `<div class="row"><span>${x.to ? `${date(x.from)} – ${date(x.to)}` : `seit ${date(x.from)}`}</span><span>${nf(x.km)} ${dist(v)}</span></div>`).join('');
  const act = (what, label, cls = '') => `<button type="button" class="btn ${cls}" data-tire="${what}" data-id="${esc(s.id)}">${label}</button>`;
  return `<section class="card tire${t.mounted ? ' on' : ''}">
    <h3><span class="ic">${svg(SPEC_ICON.tire, 20)}</span><span>${esc(s.season) || 'Radsatz'}${same && (f || s.sizeFront) ? `<br><span class="muted">${esc([f, s.sizeFront].filter(Boolean).join(' · '))}</span>` : ''}</span>
      <span class="pill ${t.mounted ? 'on' : ''}">${t.mounted ? 'montiert' : 'eingelagert'}</span></h3>
    <table><thead><tr><th></th><th>Alter</th><th>Gefahren</th><th>Profil</th></tr></thead><tbody>
      ${axle(moto ? 'Vorderrad' : 'Vorne', f, s.sizeFront, t.front)}${axle(moto ? 'Hinterrad' : 'Hinten', r, s.sizeRear, t.rear)}</tbody></table>
    ${t.since ? `<p>Montiert seit ${date(t.since)}${t.seasonKm != null && t.stints.length > 1 ? ` · diese Saison ${nf(t.seasonKm)} ${dist(v)}` : ''}</p>` : ''}
    ${remainingLine(t, v)}${wearText ? `<p>Abrieb je ${nf(per)} ${dist(v)}: ${wearText}</p>` : ''}
    ${age ? `<p class="${age === 2 ? 'err' : 'warn'}">Reifenalter: ${age === 2 ? 'bitte erneuern' : 'Austausch erwägen'}</p>` : ''}
    ${t.betterFront ? '<p class="warn">Vorne mehr Profil als hinten. Die Reifen mit mehr Profil gehören auf die Hinterachse – sie hält das Auto in der Spur.</p>' : ''}
    ${s.note ? `<p class="muted">${esc(s.note)}</p>` : ''}
    ${stints ? `<details><summary>Laufleistung je Saison</summary>${stints}</details>` : ''}
    <div class="actions">${t.mounted ? act('store', 'Einlagern') : act('mount', 'Montieren', 'primary')}${act('measure', 'Profil messen')}${act('renew', 'Neue Reifen')}
      ${moto ? '' : act('swap', 'Vorne/hinten tauschen')}${act('edit', 'Bearbeiten')}</div></section>`;
}

function viewTires(v) {
  const order = S.summaries[v.id].tires.map(t => t.id);
  const sets = of(S.data.tireSets, v.id).sort((a, b) => order.indexOf(a.id) - order.indexOf(b.id));
  const due = S.summaries[v.id].tiresDue;
  const hint = due ? `<div class="note due-note"><b>${esc(due)}</b><span class="actions"><button type="button" class="btn primary" data-tire="change">Radwechsel eintragen</button>
    <button type="button" class="btn" data-tire="season">Erledigt</button></span></div>` : '';
  if (!sets.length) return '<div class="card"><p class="muted">Legen Sie z. B. Sommer- und Winterräder als Radsatz an. Beim Radwechsel wählen Sie dann nur noch aus, welcher Satz runter und welcher drauf kommt.</p></div>';
  return `${hint}<div class="cards tires">${sets.map(s => tireCard(v, s)).join('')}</div>`;
}

function bindTires(v) {
  const change = preset => openForm('service', null, { category: 'Reifen', title: 'Radwechsel', ...wheelChange(v), ...preset }, null, 'Radwechsel');
  const actions = {
    change: () => change({}),
    // Ein anderer Satz geht herunter, dieser kommt drauf
    mount: id => change({ tireSetId: id }),
    store: () => change({}),
    edit: id => openForm('tireSet', id),
    measure: id => measureTires(v, id),
    renew: id => renewTires(v, id),
    swap: id => swapAxles(v, id),
    season: async () => { try { await post('/api/web/tires/season-done', { id: v.id }); await reload(); } catch (e) { toast(e.message); } },
  };
  document.querySelectorAll('[data-tire]').forEach(b => b.addEventListener('click', () => actions[b.dataset.tire](b.dataset.id)));
}

const newTread = m => Object.fromEntries(Object.entries(m).filter(([, x]) => x[1] != null).map(([k, x]) => [k, x[1]]));

function measureTires(v, id) {
  const t = setView(v, id);
  new FormDialog({
    title: 'Profil messen', intro: esc(t.label), v, rec: { timestamp: Date.now(), odometer: odoOf(v), tread: {} },
    fields: [
      field('timestamp', 'Datum', 'date', { req: true }), field('odometer', `Kilometerstand (${dist(v)})`, 'int', { req: t.mounted }),
      field('tread', 'Profiltiefe', 'tread', { cols: [[1, '']] }),
    ],
    check: x => Object.keys(newTread(x.tread)).length ? {} : { tread: 'Bitte mindestens einen Wert eintragen' },
    save: x => post('/api/web/tires/measure', { setId: id, timestamp: x.timestamp, odometer: x.odometer, tread: newTread(x.tread) }),
  });
}

function renewTires(v, id) {
  const s = S.data.tireSets.find(x => x.id === id), moto = v.vehicleType === 'Motorrad';
  const one = x => x.front !== x.rear;
  new FormDialog({
    title: 'Neue Reifen', v, submit: 'Eintragen',
    intro: `${esc(setView(v, id).label)}. Laufleistung und Abrieb zählen auf der erneuerten Achse neu. In der Service-Historie entsteht ein Eintrag.`,
    rec: { front: true, rear: false, move: false, timestamp: Date.now(), odometer: odoOf(v), brand: s.brandFront, model: s.modelFront, size: s.sizeFront, dot: '', tread: {} },
    fields: [
      field('front', moto ? 'Vorderrad' : 'Vorderachse', 'bool'), field('rear', moto ? 'Hinterrad' : 'Hinterachse', 'bool'),
      field('tip', 'Tipp: Die Reifen mit dem meisten Profil gehören auf die Hinterachse. Neue Reifen kommen also nach hinten, die bisherigen Hinterreifen nach vorne.', 'note', { show: x => !moto && x.front && !x.rear }),
      field('move', x => x.rear ? 'Bisherige Hinterreifen nach vorne' : 'Bisherige Vorderreifen nach hinten', 'bool', { show: x => !moto && one(x),
        hint: x => `Die alten ${x.rear ? 'Vorderreifen' : 'Hinterreifen'} fallen weg. Laufleistung, Alter und Profil ziehen mit.` }),
      field('timestamp', 'Datum', 'date', { req: true }), field('odometer', `Kilometerstand (${dist(v)})`, 'int'),
      field('cost', `Kosten (${esc(v.currency || '€')})`, 'dec'), field('workshop', 'Werkstatt'),
      field('brand', 'Hersteller', 'combo', { opts: S.options.tireBrands }), field('model', 'Reifenname'),
      field('size', 'Größe', 'text', { hint: 'z. B. 245/40 R19 98Y' }), field('dot', 'DOT', 'text', { hint: x => dotText(x.dot) }),
      field('tread', 'Profiltiefe der neuen Reifen <span class="muted">(freiwillig, Ausgangswert für den Abrieb)</span>', 'tread', { cols: [[1, '']] }),
    ],
    changed: (form, name, x) => {
      if (name !== 'front' && name !== 'rear') return;
      // Hinten neu: üblich ist, die bisherigen Hinterreifen nach vorne zu setzen
      form.elements.move.checked = x.rear && !x.front;
      const k = x.rear && !x.front ? 'Rear' : 'Front';
      for (const n of ['brand', 'model', 'size']) form.elements[n].value = s[n + k] || '';
    },
    check: x => ({ ...(x.front || x.rear ? {} : { rear: 'Bitte mindestens eine Achse wählen' }), ...(x.dot && dotAge(x.dot) == null ? { dot: 'Kein gültiges Datum, z. B. 2321' } : {}) }),
    save: ({ tip, ...x }) => post('/api/web/tires/renew', { ...x, setId: id, move: x.move && one(x), tread: newTread(x.tread) }),
  });
}

function swapAxles(v, id) {
  new FormDialog({
    title: 'Räder vorne und hinten tauschen?', submit: 'Tauschen', v, rec: { odometer: odoOf(v) },
    intro: 'Reifen, DOT, Laufleistung und Profil wechseln gemeinsam die Achse, links bleibt links. Das wird als Service-Eintrag gespeichert.',
    fields: [field('odometer', `Kilometerstand (${dist(v)})`, 'int', { wide: true })],
    save: x => post('/api/web/tires/swap', { setId: id, odometer: x.odometer }),
  });
}
