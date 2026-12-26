// Einstellungen: Nextcloud, Geräte, Datensicherung, Konto.
'use strict';

const KEEP = '\u0000keep';   // Passwort unverändert lassen
function viewSettings() {
  const nc = S.sync.nextcloud;
  return `<h2>Nextcloud-Abgleich</h2>
    <div class="card">
      <p class="muted">Derselbe Ordner wie in der App unter „Synchronisation“. Garage gleicht dann wie ein weiteres Gerät mit Nextcloud ab.</p>
      <p id="ncStatus"></p>
      <form id="ncForm">
        <label>Server<input name="server" required inputmode="url" placeholder="cloud.example.org" value="${esc(nc?.server)}"></label>
        <div class="actions"><button type="button" class="btn${nc ? '' : ' primary'}" id="ncLogin">Bei Nextcloud anmelden</button></div>
        <label>Benutzername<input name="username" required autocomplete="off" value="${esc(nc?.username)}"></label>
        <label>App-Passwort<input name="password" type="password" autocomplete="new-password" ${nc ? 'placeholder="unverändert"' : 'required'}></label>
        <div class="row"><div><div class="muted">Ordner</div><b id="ncFolder"></b></div><button type="button" class="btn" id="ncPick">Ordner wählen</button></div>
        <label>Passwort der Verschlüsselung (nur wenn in der App eingeschaltet)<input name="e2ePassword" type="password" autocomplete="new-password" placeholder="${nc?.encrypted ? 'unverändert' : 'leer = keine Verschlüsselung'}"></label>
        <div class="actions"><button class="btn primary">Speichern und abgleichen</button>
          ${nc ? '<button type="button" class="btn danger" id="ncRemove">Entfernen</button>' : ''}</div>
      </form>
      <p id="ncMsg" aria-live="polite"></p>
    </div>
    <h2>Geräte</h2>
    <div class="card">
      <p class="muted">Jedes Gerät bekommt einen eigenen Schlüssel. Ein entferntes Gerät kommt sofort nicht mehr hinein.</p>
      ${deviceRows()}
      <form id="devForm" class="actions"><input name="name" required placeholder="Name, z. B. Headunit" style="flex:1;max-width:280px"><button class="btn">+ Gerät</button></form>
      <div id="devToken" aria-live="polite"></div>
    </div>
    <h2>Datensicherung</h2>
    <div class="card"><p class="muted">Alle Fahrzeuge, Einträge, Fotos, Belege und Strecken in einer ZIP-Datei. Es ist dasselbe Format wie in der App: Sicherungen lassen sich in beide Richtungen einspielen.
      Beim Wiederherstellen gewinnt je Eintrag die neuere Fassung, es geht also nichts Neueres verloren.</p>
      <div class="actions"><a class="btn" href="/api/web/backup" download>Sicherung herunterladen</a><label class="btn">Wiederherstellen …<input type="file" id="restore" accept=".zip" class="hidden-input"></label></div><p id="restoreMsg" aria-live="polite"></p>
      <h3>Nächtliche Sicherungen</h3><p class="muted">Garage sichert jede Nacht, wenn sich etwas geändert hat, und hebt die letzten sieben Tage und davor je Woche einen Stand auf, insgesamt fünf Wochen.</p><div id="stands"></div></div>
    <h2>Konto</h2>
    <div class="card account"><div class="row"><span class="me">${myAvatar()}<span><b>${esc(S.user)}</b>${S.admin ? ' <span class="pill">Verwalter</span>' : ''}<br><span class="muted">Angemeldet</span></span></span>
        <span class="actions"><label class="btn">${S.photo ? 'Bild ändern' : 'Profilbild wählen'}<input type="file" id="myPhoto" accept="image/*"></label>${S.photo ? '<button class="btn danger" id="noPhoto">Entfernen</button>' : ''}</span></div>
      <div class="row"><span><span class="muted">Mailadresse</span><br>${S.email ? esc(S.email) : 'keine eingetragen'}</span><button class="btn" id="myMail">Ändern</button></div>
      ${S.ownPassword ? '<div class="row"><span class="muted">Eigenes Passwort</span><button class="btn" id="myPassword">Ändern</button></div>' : ''}</div>
    ${S.admin ? `<h2>Mailversand</h2><div class="card" id="mailCard"><p class="muted">Wird geladen …</p></div><h2>Protokoll</h2>${logCard}` : ''}`;
}

function bindSettings() {
  bindNextcloud(S.sync.nextcloud);
  renderSync();
  bindDevices();
  bindAccount();
  bindLog();
  loadStands().catch(e => { document.getElementById('stands').innerHTML = `<p class="err">${esc(e.message)}</p>`; });
  document.getElementById('restore').addEventListener('change', e => e.target.files[0] && restoreBackup(e.target.files[0]));
}

/** Verbindung zu Nextcloud: anmelden, Ordner wählen, speichern, entfernen; [nc] = bisherige oder null. */
function bindNextcloud(nc) {
  const msg = (t, ok) => { const m = document.getElementById('ncMsg'); m.className = ok ? 'ok' : 'err'; m.textContent = t; };
  const f = document.getElementById('ncForm');
  let folder = nc?.folder || '';
  const showFolder = () => { document.getElementById('ncFolder').textContent = '/' + folder; };
  showFolder();
  const values = () => {
    const d = Object.fromEntries(new FormData(f));
    if (nc && !d.password) d.password = KEEP;
    if (nc?.encrypted && !d.e2ePassword) d.e2ePassword = KEEP;
    return { ...d, folder };
  };
  document.getElementById('ncLogin').addEventListener('click', () => loginNextcloud(f, values, msg));
  document.getElementById('ncPick').addEventListener('click', () => pickFolder(values(), x => { folder = x; showFolder(); msg('Zum Übernehmen bitte speichern.', true); }));
  f.addEventListener('submit', async e => {
    e.preventDefault();
    msg('Gleiche ab …', true);
    try { const r = await post('/api/web/nextcloud', values()); await reload(); msg(r.message, r.ok); }
    catch (err) { msg(err.message, false); }
  });
  document.getElementById('ncRemove')?.addEventListener('click', async () => {
    try { const r = await api('/api/web/nextcloud', { method: 'DELETE' }); await reload(); msg(r.message, true); }
    catch (err) { msg(err.message, false); }
  });
}

function bindDevices() {
  const df = document.getElementById('devForm');
  df?.addEventListener('submit', async e => {
    e.preventDefault();
    try {
      const r = await api('/api/web/devices', { method: 'POST', body: JSON.stringify({ name: new FormData(df).get('name') }) });
      await reload();
      document.getElementById('devToken').innerHTML = `<div class="note"><p>Schlüssel für „${esc(r.device.name)}“ – er wird nur jetzt angezeigt:</p><p><code>${esc(r.token)}</code></p></div>`;
    } catch (err) { document.getElementById('devToken').innerHTML = `<p class="err">${esc(err.message)}</p>`; }
  });
  document.querySelectorAll('[data-del]').forEach(b => b.addEventListener('click', async () => {
    try { await api('/api/web/devices/' + encodeURIComponent(b.dataset.del), { method: 'DELETE' }); await reload(); }
    catch (err) { alertInline(err.message); }
  }));
}

/** Anmeldung im Browserfenster von Nextcloud; trägt Benutzer und App-Passwort in das Formular [f] ein. */
async function loginNextcloud(f, values, msg) {
  if (!f.server.value.trim()) return msg('Bitte zuerst den Server eintragen.', false);
  // Fenster sofort öffnen – nach dem Warten auf den Server würde es der Browser blockieren
  const win = window.open('', '_blank');
  try {
    const { loginUrl } = await post('/api/web/nextcloud/login', values());
    if (!win) return msg('Der Browser hat das Anmeldefenster blockiert – bitte Pop-ups für Garage erlauben.', false);
    win.opener = null;
    win.location.href = loginUrl;
    msg('Bitte im neuen Fenster bei Nextcloud anmelden und den Zugriff erlauben …', true);
    for (let i = 0; i < 300 && f.isConnected; i++) {
      await new Promise(r => setTimeout(r, 2000));
      const r = await post('/api/web/nextcloud/login/poll');
      if (!r.loginName) continue;
      f.username.value = r.loginName;
      f.password.value = r.appPassword;
      return msg(`Angemeldet als ${r.loginName}. Jetzt den Ordner wählen und speichern.`, true);
    }
    if (f.isConnected) msg('Die Anmeldung ist abgelaufen – bitte erneut versuchen.', false);
  } catch (err) { if (win && !win.closed) win.close(); msg(err.message, false); }
}

/** In Stücken hochladen: So passt auch eine große Sicherung durch den Reverse Proxy. */
async function restoreBackup(file) {
  const PART = 8 * 1024 * 1024, msg = (t, cls) => { const m = document.getElementById('restoreMsg'); if (m) { m.className = cls; m.textContent = t; } };
  try {
    for (let at = 0; at === 0 || at < file.size; at += PART) {
      msg(`Wird hochgeladen … ${nf(100 * at / Math.max(1, file.size))} %`, '');
      await api('/api/web/backup/part/' + at, { method: 'POST', body: file.slice(at, at + PART), headers: BINARY });
    }
    msg('Wird eingelesen …', '');
    const r = await post('/api/web/backup/restore');
    await reload();
    msg(r.message, 'ok');
  } catch (err) { msg(err.message, 'err'); }
}

/** Ordnerauswahl wie in der App: hinein, zurück, neuen Ordner anlegen, übernehmen. */
function pickFolder(access, done) {
  let path = access.folder;
  const ov = document.createElement('div');
  ov.className = 'overlay';
  ov.innerHTML = `<div class="dialog picker" role="dialog" aria-label="Ordner wählen"><h2>Ordner wählen</h2><div class="path"></div><div class="list"></div>
      <form class="new-folder"><input name="name" placeholder="Neuer Ordner" aria-label="Neuer Ordner"><button class="btn">Anlegen</button></form>
      <p class="err" aria-live="polite"></p>
      <div class="foot"><div class="right"><button type="button" class="btn cancel">Abbrechen</button><button type="button" class="btn primary use">Diesen Ordner verwenden</button></div></div></div>`;
  document.body.appendChild(ov);
  const el = c => ov.querySelector(c);
  const close = () => ov.remove();
  const join = n => (path ? path + '/' : '') + n;
  const row = (icon, name, to) => { const b = document.createElement('button'); b.type = 'button'; b.innerHTML = `${svg(icon, 20)}<span>${esc(name)}</span>`; b.addEventListener('click', () => open(to)); return b; };
  async function open(to) {
    path = to;
    el('.path').textContent = '/' + path;
    el('.err').textContent = '';
    el('.use').disabled = true;
    const list = el('.list');
    list.innerHTML = '<p class="muted">Wird geladen …</p>';
    const back = path ? [row(ICON.back, 'Übergeordneter Ordner', path.split('/').slice(0, -1).join('/'))] : [];
    try {
      const { folders } = await post('/api/web/nextcloud/folders', { ...access, folder: to });
      if (to !== path) return;   // inzwischen weitergeklickt
      list.replaceChildren(...back, ...folders.map(n => row(ICON.folder, n, join(n))));
      if (!folders.length) list.insertAdjacentHTML('beforeend', '<p class="muted">Keine Unterordner.</p>');
      el('.use').disabled = false;
    } catch (err) { if (to === path) { list.replaceChildren(...back); el('.err').textContent = err.message; } }
  }
  el('.new-folder').addEventListener('submit', async e => {
    e.preventDefault();
    const input = e.target.elements.name, name = input.value.replace(/\//g, '').trim();
    if (!name) return;
    try { await post('/api/web/nextcloud/folders/new', { ...access, folder: join(name) }); input.value = ''; open(join(name)); }
    catch (err) { el('.err').textContent = err.message; }
  });
  el('.cancel').addEventListener('click', close);
  el('.use').addEventListener('click', () => { close(); done(path); });
  ov.addEventListener('click', e => { if (e.target === ov) close(); });
  ov.addEventListener('keydown', e => { if (e.key === 'Escape') close(); });
  open(path);
  el('.cancel').focus();
}

const alertInline = t => { document.getElementById('devToken').innerHTML = `<p class="err">${esc(t)}</p>`; };
