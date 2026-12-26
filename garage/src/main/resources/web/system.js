// Garage – Betrieb: Geräte mit ihrem Zustand, nächtliche Sicherungen; für Verwalter Version und Protokoll.
'use strict';

const megabytes = b => b < 1e6 ? nf(b / 1e3) + ' KB' : nf(b / 1e6, b < 1e7 ? 1 : 0) + ' MB';

// ---------------- Geräte ----------------
/** Was das Gerät beim letzten Abgleich über sich gemeldet hat (ab App-Version 1.35). */
function deviceFacts(d) {
  const s = d.status;
  if (!s) return '';
  const v = s.fixedVehicle && vehicle(s.fixedVehicle);
  const facts = [`App ${esc(s.app)}`, `Android ${esc(s.android)}`, esc(s.model), v && `fest in „${esc(v.name)}“`].filter(Boolean).join(' · ');
  const last = [s.odometerAt && `Kilometerstand gelesen ${dateTime(s.odometerAt)}`, s.tripAt && `letzte Fahrt ${dateTime(s.tripAt)}`].filter(Boolean).join(' · ');
  const bad = [s.batteryLimited && ['warn', 'Die Akku-Optimierung ist aktiv, Android kann die App im Standby beenden.'],
    s.exitAt && [s.exitFailed ? 'err' : 'warn', `App zuletzt beendet ${dateTime(s.exitAt)}: ${esc(s.exit)}`]].filter(Boolean);
  return `<span class="state">${facts}${last ? '<br>' + last : ''}${bad.map(([kind, text]) => `<br><span class="${kind}">${text}</span>`).join('')}</span>`;
}

const deviceRows = () => S.devices.map(d => `<div class="row"><span><b>${esc(d.name)}</b>
    <span class="muted">· ${d.lastSeen ? 'zuletzt ' + dateTime(d.lastSeen) : 'noch nicht verbunden'}</span>${deviceFacts(d)}</span>
    <button class="btn danger" data-del="${esc(d.id)}">Entfernen</button></div>`).join('') || '<p class="muted">Noch kein Gerät verbunden.</p>';

// ---------------- Nächtliche Sicherungen ----------------
async function loadStands() {
  const stands = await api('/api/web/backup/stands'), box = document.getElementById('stands');
  if (!box) return;
  box.innerHTML = stands.length ? stands.map(s => `<div class="row"><span>${dateTime(s.at)} <span class="muted">· ${megabytes(s.bytes)}</span></span>
      <span class="actions"><a class="btn small" href="/api/web/backup/stands/${encodeURIComponent(s.name)}" download>Herunterladen</a><button class="btn small" data-stand="${esc(s.name)}">Zurückholen</button></span></div>`).join('')
    : '<p class="muted">Noch keine – die erste entsteht in der kommenden Nacht.</p>';
  box.querySelectorAll('[data-stand]').forEach(b => b.addEventListener('click', () => bringBack(stands.find(s => s.name === b.dataset.stand))));
}
const bringBack = s => new FormDialog({
  title: 'Stand zurückholen', submit: 'Zurückholen', rec: {},
  intro: `Einträge bekommen wieder den Inhalt vom ${dateTime(s.at)}, seitdem gelöschte kommen zurück – auch auf allen Geräten. Was seitdem neu dazugekommen ist, bleibt, und der Kilometerstand geht nicht zurück. Der jetzige Stand wird vorher gesichert.`,
  fields: [], save: () => post(`/api/web/backup/stands/${encodeURIComponent(s.name)}/restore`), done: r => toast(r.message),
});

// ---------------- Version ----------------
/** Unten links, nur für Verwalter; mit Hinweis, sobald es ein neueres Image gibt. */
const versionLine = () => !S.admin ? '' : S.update
  ? `<button type="button" class="version" id="version">Garage ${esc(S.version)} <span class="pill on">${esc(S.update)} verfügbar</span></button>`
  : `<div class="version">Garage ${esc(S.version)}</div>`;
function bindVersion() {
  document.getElementById('version')?.addEventListener('click', () => {
    const ov = document.createElement('div');
    ov.className = 'overlay';
    ov.innerHTML = `<div class="dialog" role="dialog" aria-label="Neue Version"><h2>Garage ${esc(S.update)} ist verfügbar</h2>
      <p>Hier läuft ${esc(S.version)}. Zum Aktualisieren auf dem Server im Ordner von Garage nacheinander ausführen:</p>
      <pre>docker compose pull</pre><pre>docker compose up -d</pre>
      <p class="muted">Danach lädt sich diese Seite von selbst neu.</p><div class="foot"><div class="right"><button type="button" class="btn primary">Schließen</button></div></div></div>`;
    document.body.append(ov);
    ov.addEventListener('click', e => { if (e.target === ov || e.target.matches('.btn')) ov.remove(); });
    ov.querySelector('.btn').focus();
  });
}

// ---------------- Protokoll ----------------
const LEVELS = { INFO: '', WARN: 'warn', ERROR: 'err' };
const logCard = `<div class="card log" id="logCard">
    <div class="actions"><label class="chip"><input type="checkbox" id="logBad"> nur Warnungen und Fehler</label><input id="logFind" type="search" placeholder="Suchen" aria-label="Im Protokoll suchen">
      <button class="btn small" id="logPause">Anhalten</button><button class="btn small" id="logSave">Speichern</button></div>
    <div class="lines" id="logLines" tabindex="0" role="log" aria-label="Protokoll"></div>
    <p class="muted" id="logState" aria-live="polite">Wird geladen …</p></div>`;

/** Holt alle zwei Sekunden die neuen Zeilen, solange die Seite offen und sichtbar ist. */
function bindLog() {
  const card = document.getElementById('logCard');
  if (!card) return;
  const el = id => document.getElementById(id), box = el('logLines'), clock = at => new Date(at).toLocaleTimeString('de-DE');
  let lines = [], paused = false, day = '';
  const wanted = l => (!el('logBad').checked || l.level !== 'INFO') && `${l.source} ${l.text} ${l.details || ''}`.toLowerCase().includes(el('logFind').value.trim().toLowerCase());
  const row = l => {
    const d = date(l.at), head = d === day ? '' : `<div class="day">${d}</div>`;
    day = d;
    return `${head}<div class="${LEVELS[l.level] ?? ''}"><time>${clock(l.at)}</time> <span class="src">${esc(l.source)}</span> ${esc(l.text)}${l.details ? `<details><summary>Einzelheiten</summary><pre>${esc(l.details)}</pre></details>` : ''}</div>`;
  };
  const atEnd = () => box.scrollHeight - box.scrollTop - box.clientHeight < 40;
  const state = () => { el('logState').textContent = paused ? 'Angehalten.' : 'Läuft mit. Die letzten 2000 Meldungen seit dem Start von Garage.'; };
  const redraw = () => { day = ''; box.innerHTML = lines.filter(wanted).map(row).join('') || '<div class="none">Keine Meldungen.</div>'; box.scrollTop = box.scrollHeight; };
  async function poll() {
    if (!card.isConnected) return;
    if (!paused && !document.hidden) try {
      const news = (await api('/api/web/log?after=' + (lines.at(-1)?.id || 0))).lines, first = !lines.length;
      lines = lines.concat(news).slice(-2000);
      if (first) redraw();
      else if (news.some(wanted)) {
        // Wer nach oben geblättert hat, bleibt dort
        const follow = atEnd();
        box.querySelector('.none')?.remove();
        box.insertAdjacentHTML('beforeend', news.filter(wanted).map(row).join(''));
        if (follow) box.scrollTop = box.scrollHeight;
      }
      state();
    } catch (e) { el('logState').textContent = 'Keine Verbindung: ' + e.message; }
    setTimeout(poll, 2000);
  }
  el('logBad').addEventListener('change', redraw);
  el('logFind').addEventListener('input', redraw);
  el('logPause').addEventListener('click', e => { paused = !paused; e.target.textContent = paused ? 'Weiter' : 'Anhalten'; state(); });
  el('logSave').addEventListener('click', () => {
    const text = lines.filter(wanted).map(l => `${date(l.at)} ${clock(l.at)} ${l.level} ${l.source} - ${l.text}${l.details ? '\n' + l.details : ''}`).join('\n');
    const a = Object.assign(document.createElement('a'), { href: URL.createObjectURL(new Blob([text], { type: 'text/plain' })), download: 'garage-protokoll.txt' });
    a.click();
    URL.revokeObjectURL(a.href);
  });
  poll();
}

// ---------------- Lücken im Fahrtenbuch ----------------
let allGaps = false;
function gapsCard(v) {
  const gaps = S.summaries[v.id].gaps, shown = allGaps ? gaps : gaps.slice(0, 3);
  if (!gaps.length) return '';
  return `<div class="card gaps"><h3>Nicht aufgezeichnet</h3>${shown.map((g, i) => `<div class="row"><span><b>${nf(g.endKm - g.startKm)} ${dist(v)}</b> zwischen ${dateTime(g.from)} und ${dateTime(g.to)}
      ${g.startPlace || g.endPlace ? `<br><span class="muted">${esc(g.startPlace || '–')} → ${esc(g.endPlace || '–')}</span>` : ''}</span><button class="btn small" data-gap="${i}">Nachtragen</button></div>`).join('')}
    ${gaps.length > shown.length ? `<button class="link" id="moreGaps">Alle ${nf(gaps.length)} zeigen</button>` : ''}</div>`;
}
function bindGaps(v) {
  document.getElementById('moreGaps')?.addEventListener('click', () => { allGaps = true; render(); });
  document.querySelectorAll('[data-gap]').forEach(b => b.addEventListener('click', () => {
    const { from, to, ...rest } = S.summaries[v.id].gaps[b.dataset.gap];
    openForm('trip', null, { startTime: from, endTime: to, ...rest });
  }));
}
