// Garage – Benutzerverwaltung (nur für Verwalter).
'use strict';

let accounts = null;   // zuletzt geladene Liste

function viewUsers() {
  if (!accounts) return '<p class="muted">Wird geladen …</p>';
  const card = u => {
    const seen = Math.max(0, ...u.devices.map(d => d.lastSeen));
    const how = [u.oidc && 'über Authelia', u.local && 'eigenes Passwort mit Code'].filter(Boolean).join(' · ') || (accounts.oidc ? 'wartet auf die erste Anmeldung über Authelia' : 'noch keine Anmeldung möglich');
    return `<button type="button" class="card user" data-user="${esc(u.id)}">${avatar(u.name, u.photo && `/api/web/users/${encodeURIComponent(u.id)}/photo?v=${u.photo}`)}
      <span class="who-is"><b>${esc(u.name)}</b> ${u.admin ? '<span class="pill on">Verwalter</span>' : ''} ${u.self ? '<span class="pill">Sie</span>' : ''}<br><span class="muted">${u.email ? esc(u.email) + '<br>' : ''}Anmeldung: ${how}</span></span>
      <span class="muted facts">${nf(u.vehicles)} ${u.vehicles === 1 ? 'Fahrzeug' : 'Fahrzeuge'} · ${nf(u.devices.length)} ${u.devices.length === 1 ? 'Gerät' : 'Geräte'}<br>${seen ? 'zuletzt ' + dateTime(seen) : 'noch nie abgeglichen'}</span></button>`;
  };
  return `<p class="muted">Jeder Benutzer hat seinen eigenen Bestand. Als Verwalter sehen Sie hier Konten und Geräte, nicht die Daten der anderen.</p><div class="users">${accounts.users.map(card).join('')}</div>`;
}

async function loadUsers() {
  accounts = await api('/api/web/users');
  if (route.view !== 'benutzer') return;
  document.getElementById('view').innerHTML = viewUsers();
  document.querySelectorAll('[data-user]').forEach(b => b.addEventListener('click', () => editUser(accounts.users.find(u => u.id === b.dataset.user))));
}
function bindUsers() {
  document.getElementById('newUser').addEventListener('click', addUser);
  loadUsers().catch(e => { document.getElementById('view').innerHTML = `<p class="err">${esc(e.message)}</p>`; });
}

function addUser() {
  const both = accounts?.oidc && accounts?.local, OIDC = 'Über Authelia', LOCAL = 'Eigenes Passwort mit Code';
  new FormDialog({
    title: 'Benutzer anlegen', submit: 'Anlegen', rec: { name: '', login: accounts?.oidc ? OIDC : LOCAL, admin: false, email: '', invite: !!accounts?.mail },
    fields: [
      field('name', 'Name', 'text', { req: true, wide: true, hint: x => x.login === LOCAL ? '' : 'Genau wie der Benutzername in Authelia. Bei der ersten Anmeldung wird das Konto damit verknüpft.' }),
      ...(both ? [field('login', 'Anmeldung', 'select', { req: true, wide: true, opts: [OIDC, LOCAL], hint: x => x.login === LOCAL && !x.invite ? 'Garage erzeugt Passwort und Schlüssel für die Authenticator-App und zeigt sie einmal an.' : '' })] : []),
      field('email', 'Mailadresse <span class="muted">(freiwillig)</span>', 'text', { wide: true }),
      ...(accounts?.mail ? [field('invite', 'Einladung per Mail schicken', 'bool', { hint: x => !x.invite ? '' : x.login === LOCAL ? 'Der Benutzer legt Passwort und Code über einen Link selbst fest. Sie bekommen sie nicht zu sehen.' : 'Mit dem Hinweis auf die Anmeldung über Authelia.' })] : []),
      field('admin', 'Verwalter (darf Benutzer anlegen, ändern und löschen)', 'bool'),
    ],
    check: x => x.invite && !x.email ? { email: 'Für die Einladung nötig' } : {},
    save: x => post('/api/web/users', { name: x.name, admin: x.admin, local: x.login === LOCAL, email: x.email, invite: !!x.invite }),
    done: r => r.credentials ? showCredentials(r.credentials) : toast(r.message),
  });
}

function editUser(u) {
  const path = '/api/web/users/' + encodeURIComponent(u.id);
  new FormDialog({
    title: esc(u.name), rec: { name: u.name, admin: u.admin, email: u.email || '' }, remove: u.self ? null : () => api(path, { method: 'DELETE' }),
    removeNote: `Alle Fahrzeuge, Einträge, Fotos und Belege von „${u.name}“ in Garage werden gelöscht. Das lässt sich nicht rückgängig machen. Die Daten in der App und in Nextcloud bleiben.` +
      (accounts.oidc ? ' Wer in Authelia weiter Zugang hat, kann sich später neu anmelden und beginnt dann leer.' : ''),
    fields: [
      field('name', 'Name', 'text', { req: true, wide: true }),
      field('email', 'Mailadresse', 'text', { wide: true, hint: 'Für vergessene Passwörter und Hinweise auf Änderungen am Konto.' }),
      field('admin', 'Verwalter', 'bool', { show: () => !u.self }),
      field('self', 'Die Verwaltung können Sie sich nicht selbst entziehen und Ihr eigenes Konto hier nicht löschen.', 'note', { plain: true, show: () => u.self }),
      field('login', `Eigenes Passwort mit Code: <b>${u.local ? 'vorhanden' : 'keines'}</b><span class="actions"><button type="button" class="btn" data-act="reset">${u.local ? 'Neue Zugangsdaten erzeugen' : 'Passwort und Code erzeugen'}</button>
        ${accounts.mail && u.email ? '<button type="button" class="btn" data-act="invite">Einladung schicken</button>' : ''}
        ${u.local && accounts.oidc ? '<button type="button" class="btn danger" data-act="nolocal">Passwort entfernen</button>' : ''}</span>`, 'note', { plain: true, show: () => accounts.local }),
      ...(u.devices.length ? [field('devices', `<b>Geräte</b>${u.devices.map(d => `<div class="row"><span>${esc(d.name)} <span class="muted">· ${d.lastSeen ? 'zuletzt ' + dateTime(d.lastSeen) : 'noch nicht verbunden'}</span></span>
        <button type="button" class="btn danger small" data-device="${esc(d.id)}">Entfernen</button></div>`).join('')}`, 'note', { plain: true })] : []),
    ],
    save: x => post(path, { name: x.name, admin: x.admin, email: x.email }), done: r => toast(r?.message),
  });
  const dialog = [...document.querySelectorAll('.overlay')].pop(), fail = e => { dialog.querySelector('#formErr').textContent = e.message; };
  const reopen = () => { dialog.remove(); loadUsers().then(() => editUser(accounts.users.find(x => x.id === u.id))); };
  /** Erst beim zweiten Druck ausführen: Beides sperrt sofort jemanden aus. */
  const twice = (b, action) => b?.addEventListener('click', async () => {
    if (!b.dataset.sure) { b.dataset.sure = '1'; b.textContent = 'Wirklich?'; return; }
    try { await action(); } catch (e) { fail(e); }
  });
  twice(dialog.querySelector('[data-act=reset]'), async () => { const r = await post(path + '/login'); dialog.remove(); loadUsers(); showCredentials(r.credentials); });
  twice(dialog.querySelector('[data-act=invite]'), async () => { const r = await post(path + '/invite'); dialog.remove(); toast(r.message); });
  twice(dialog.querySelector('[data-act=nolocal]'), async () => { await api(path + '/login', { method: 'DELETE' }); reopen(); });
  dialog.querySelectorAll('[data-device]').forEach(b => twice(b, async () => { await api(`${path}/devices/${encodeURIComponent(b.dataset.device)}`, { method: 'DELETE' }); reopen(); }));
}

/** Zugangsdaten: nur dieses eine Mal sichtbar, deshalb schließt der Dialog nur über den Knopf. */
function showCredentials(c) {
  const ov = document.createElement('div');
  ov.className = 'overlay';
  ov.innerHTML = `<div class="dialog" role="dialog" aria-label="Zugangsdaten"><h2>Zugangsdaten für ${esc(c.name)}</h2>
    <p class="note">Diese Angaben werden nur jetzt angezeigt. Bitte sicher weitergeben oder gleich einrichten.</p>
    <div class="creds"><svg viewBox="0 0 ${c.size} ${c.size}" role="img" aria-label="QR-Code für die Authenticator-App" shape-rendering="crispEdges"><rect width="${c.size}" height="${c.size}" fill="#fff"/><path d="${c.qr}" fill="#000"/></svg>
      <div><p><span class="muted">1. QR-Code mit einer Authenticator-App scannen oder den Schlüssel eintippen:</span><br><code>${esc(c.totpSecret.replace(/(.{4})/g, '$1 ').trim())}</code></p>
        <p><span class="muted">2. Mit Name, Passwort und dem Code aus der App anmelden:</span><br>Name: <code>${esc(c.name)}</code><br>Passwort: <code>${esc(c.password)}</code></p></div></div>
    <div class="foot"><div class="right"><button type="button" class="btn primary">Notiert, schließen</button></div></div></div>`;
  document.body.append(ov);
  ov.querySelector('.btn').addEventListener('click', () => ov.remove());
  ov.querySelector('.btn').focus();
}
