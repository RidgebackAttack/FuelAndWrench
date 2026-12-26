// Tabellen: sortieren, nach und nach zeichnen, Zeile anklicken.
'use strict';

/** So viele Zeilen stehen sofort da, der Rest folgt in Portionen – lange Listen halten die Seite sonst spürbar an. */
const ROWS = 100;
let waiting = [];       // noch nicht gezeichnete Zeilen je Tabelle
let drawn = {};         // schon gezeichnete Zeilen je Tabelle dieser Ansicht: Nach dem Speichern bleibt man an derselben Stelle

/** cols: [Titel, Wert(x) für Sortierung, Anzeige(x) als HTML, 'num'?]; edit: Art der Einträge (Zeile anklickbar) */
function table(key, rows, cols, defaultSort, edit) {
  if (!rows.length) return '<div class="table-wrap"><div class="empty">Keine Einträge.</div></div>';
  const s = sorts[key] || defaultSort || { i: 0, dir: -1 };
  const sorted = [...rows].sort((a, b) => {
    const x = cols[s.i][1](a), y = cols[s.i][1](b);
    return (x > y ? 1 : x < y ? -1 : 0) * s.dir;
  });
  const head = cols.map((c, i) => `<th data-t="${key}" data-i="${i}" class="${c[3] || ''}" ${i === s.i ? `aria-sort="${s.dir > 0 ? 'ascending' : 'descending'}"` : ''}>${c[0]}${i === s.i ? ` <span class="arrow">${s.dir > 0 ? '▲' : '▼'}</span>` : ''}</th>`).join('');
  const draw = list => list.map(r => (edit ? `<tr class="editable" data-edit="${edit}" data-id="${esc(r.id)}" tabindex="0">` : '<tr>') +
    cols.map(c => `<td class="${c[3] || ''}">${c[2](r)}</td>`).join('') + '</tr>').join('');
  const now = Math.max(ROWS, drawn[key] || 0), rest = sorted.slice(now);
  if (rest.length) waiting.push({ key, rest, draw });
  return `<div class="table-wrap"><table><thead><tr>${head}</tr></thead><tbody data-rows="${key}">${draw(sorted.slice(0, now))}</tbody></table></div>`;
}
const soon = window.requestIdleCallback || (f => setTimeout(f, 30));
/** Übrige Zeilen nachreichen, sobald der Browser Zeit hat. */
function fillTables() {
  for (const { key, rest, draw } of waiting) {
    const body = document.querySelector(`tbody[data-rows="${key}"]`);
    const more = () => {
      if (!body?.isConnected || !rest.length) return;
      body.insertAdjacentHTML('beforeend', draw(rest.splice(0, ROWS)));
      drawn[key] = body.rows.length;
      soon(more);
    };
    soon(more);
  }
  waiting = [];
}
function bindSort() {
  document.querySelectorAll('th[data-t]').forEach(th => th.addEventListener('click', () => {
    const k = th.dataset.t, i = Number(th.dataset.i), cur = sorts[k];
    sorts[k] = { i, dir: cur && cur.i === i ? -cur.dir : -1 };
    render();
  }));
}

function bindTables() {
  bindSort();
  fillTables();
}
/** Zeile öffnen: ein Zuhörer für alle, auch für nachgereichte Zeilen. */
function openRow(e) {
  const tr = e.target.closest?.('tr[data-edit]');
  if (tr && !e.target.closest('a')) openForm(tr.dataset.edit, tr.dataset.id);
}
document.getElementById('content').addEventListener('click', openRow);
document.getElementById('content').addEventListener('keydown', e => { if (e.key === 'Enter') openRow(e); });
document.getElementById('content').addEventListener('click', e => {
  const a = e.target.closest('[data-trip]');
  if (!a) return;
  e.preventDefault();
  selectTrip(a.dataset.trip);
});
/** Andere Fahrt auf der Karte zeigen, ohne die Liste neu zu zeichnen. */
function selectTrip(id) {
  tripSel = id;
  document.querySelectorAll('[data-trip]').forEach(a => a.classList.toggle('sel', a.dataset.trip === id));
  mapObj?.remove();
  mapObj = null;
  for (const [el, hidden] of [['map', false], ['speed', true]]) {
    const old = document.getElementById(el), fresh = old.cloneNode(false);
    fresh.className = el;
    fresh.removeAttribute('style');
    fresh.hidden = hidden;
    old.replaceWith(fresh);
  }
  showRoute();
}
