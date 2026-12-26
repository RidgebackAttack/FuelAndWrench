// Garage – Export der angezeigten Daten: Zeitraum wählen, Format anklicken, Datei kommt vom Server.
// Nutzt die Hilfen aus base.js.
'use strict';

const FORMATS = {
  pdf: ['PDF', 'Drucken und weitergeben'],
  odt: ['OpenDocument-Text', 'LibreOffice Writer, .odt'],
  ods: ['OpenDocument-Tabelle', 'LibreOffice Calc, .ods'],
  docx: ['Word', 'Microsoft Word, .docx'],
  xlsx: ['Excel', 'Microsoft Excel, .xlsx'],
  csv: ['CSV', 'Für andere Programme'],
  gpx: ['GPX', 'Aufgezeichnete Strecken'],
  zip: ['ZIP', 'Alle Dateien im Original'],
};
const OFFICE = ['pdf', 'odt', 'ods', 'docx', 'xlsx', 'csv'];
/** Je Ansicht: Name, Zeiten der Einträge für die Auswahl des Jahres (fehlt = zeitlos), Formate. */
const EXPORTS = {
  steckbrief: { title: 'Steckbrief' },
  betankungen: { title: 'Betankungen', times: v => of(S.data.refuels, v.id).map(r => r.timestamp) },
  service: { title: 'Service', times: v => of(S.data.services, v.id).map(s => s.timestamp) },
  reifen: { title: 'Reifen' },
  fahrtenbuch: { title: 'Fahrtenbuch', times: v => of(S.data.trips, v.id).map(t => t.startTime), formats: [...OFFICE, 'gpx'] },
  kosten: { title: 'Kosten', times: v => of(S.data.expenses, v.id).map(e => e.timestamp) },
  dokumente: { title: 'Dokumente', formats: ['zip'] },
  auswertung: { title: 'Auswertung', times: v => allTimes(v) },
};
const allTimes = v => ['betankungen', 'service', 'fahrtenbuch', 'kosten'].flatMap(k => EXPORTS[k].times(v));
/** Übersicht: zur Wahl steht die Akte wie in der App oder der ganze Bestand. */
const SCOPES = [
  ['akte', 'Fahrzeugakte', 'Steckbrief, Kosten je Jahr, Service-Historie und Reifen'],
  ['alles', 'Alle Daten', 'zusätzlich jede Betankung, jede Fahrt und alle Kosten'],
];

const exportButton = () => `<button class="btn soft" id="export" aria-label="Exportieren" title="Exportieren">${svg('M12 15V3m0 0L8 7m4-4l4 4M4 14v7h16v-7', 17)} <span class="wide-only">Exportieren</span></button>`;

/** [v] = null: Auswertung über alle Fahrzeuge. */
function openExport(v, view) {
  const home = v && view === 'uebersicht';
  const e = !v ? { title: 'Auswertung', times: () => vehicles().flatMap(allTimes) } : home ? { title: v.name || 'Fahrzeug', times: allTimes } : EXPORTS[view];
  const years = e.times ? [...new Set(e.times(v).map(t => new Date(t).getFullYear()))].sort((a, b) => b - a) : [];
  const ov = document.createElement('div');
  ov.className = 'overlay';
  ov.innerHTML = `<div class="dialog" role="dialog" aria-label="Exportieren"><h2>${esc(e.title)} exportieren</h2>
      ${home ? `<div class="scopes">${SCOPES.map(([k, t, d], i) => `<label class="scope"><input type="radio" name="scope" value="${k}" ${i ? '' : 'checked'}><span><b>${t}</b><br><span class="muted">${d}</span></span></label>`).join('')}</div>` : ''}
      ${years.length ? `<label>Zeitraum<select id="exYear"><option value="">Gesamter Zeitraum</option>${years.map(y => `<option>${y}</option>`).join('')}</select></label>` : ''}
      <div class="formats">${(e.formats || OFFICE).map(f => `<button type="button" class="format" data-format="${f}"><span class="ext ${f}">${f.toUpperCase()}</span><span><b>${FORMATS[f][0]}</b><br><span class="muted">${FORMATS[f][1]}</span></span></button>`).join('')}</div>
      <p class="err" aria-live="polite"></p>
      <div class="foot"><div class="right"><button type="button" class="btn cancel">Schließen</button></div></div></div>`;
  document.body.appendChild(ov);
  const close = () => ov.remove(), err = ov.querySelector('.err');
  ov.querySelectorAll('[data-format]').forEach(b => b.addEventListener('click', async () => {
    const q = new URLSearchParams({ format: b.dataset.format, zone: Intl.DateTimeFormat().resolvedOptions().timeZone });
    if (v) q.set('vehicle', v.id);
    const year = ov.querySelector('#exYear')?.value;
    if (year) q.set('year', year);
    const what = !v ? 'auswertung' : home ? ov.querySelector('[name=scope]:checked').value : view;
    err.textContent = '';
    b.classList.add('busy');
    ov.querySelectorAll('.format').forEach(x => { x.disabled = true; });
    try { await download(`/api/web/export/${what}?${q}`); close(); }
    catch (x) { err.textContent = x.message; }
    b.classList.remove('busy');
    ov.querySelectorAll('.format').forEach(x => { x.disabled = false; });
  }));
  ov.querySelector('.cancel').addEventListener('click', close);
  ov.addEventListener('click', x => { if (x.target === ov) close(); });
  ov.addEventListener('keydown', x => { if (x.key === 'Escape') close(); });
  ov.querySelector('.format').focus();
}

/** Über fetch statt Link, damit ein Fehler als Meldung erscheint und nicht als Datei gespeichert wird. */
async function download(url) {
  const r = await fetch(url, { credentials: 'same-origin' });
  if (r.status === 401 || r.redirected) { location.href = '/login'; return; }
  if (!r.ok) {
    const text = await r.text();
    let message = text;
    try { message = JSON.parse(text).message; } catch { /* kein JSON */ }
    throw new Error(message || 'Fehler ' + r.status);
  }
  const name = /filename\*=(?:utf-8|UTF-8)''([^;]+)/.exec(r.headers.get('Content-Disposition') || '')?.[1];
  const a = document.createElement('a');
  a.href = URL.createObjectURL(await r.blob());
  a.download = name ? decodeURIComponent(name) : 'Export';
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 60000);
}
