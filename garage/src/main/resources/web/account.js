// Garage – Eigenes Konto (Mailadresse, Passwort) und, für Verwalter, der Mailversand.
'use strict';

const MAIL_SECURITY = { starttls: 'STARTTLS (meist Port 587)', ssl: 'SSL/TLS (meist Port 465)', none: 'keine (nur im eigenen Netz)' };

function bindAccount() {
  document.getElementById('myMail').addEventListener('click', () => formDialog({
    title: 'Mailadresse', rec: { email: S.email || '' }, fields: [field('email', 'Mailadresse', 'text', { wide: true, hint: 'Für vergessene Passwörter und Hinweise auf Änderungen am Konto. Leer lassen, um sie zu entfernen.' })],
    save: x => post('/api/web/account/email', { email: x.email }), done: r => toast(r.message),
  }));
  document.getElementById('myPassword')?.addEventListener('click', () => formDialog({
    title: 'Passwort ändern', rec: {}, intro: 'Der Code aus der Authenticator-App bleibt derselbe. In anderen Browsern werden Sie abgemeldet.',
    fields: [field('old', 'Bisheriges Passwort', 'password', { req: true, wide: true, auto: 'current-password' }),
      field('new', 'Neues Passwort', 'password', { req: true, auto: 'new-password', hint: 'Mindestens 10 Zeichen.' }), field('repeat', 'Wiederholen', 'password', { req: true, auto: 'new-password' })],
    check: x => x.new !== x.repeat ? { repeat: 'Die beiden Passwörter sind verschieden' } : x.new.length < 10 ? { new: 'Mindestens 10 Zeichen' } : {},
    save: x => post('/api/web/account/password', { old: x.old, new: x.new }), done: r => toast(r.message),
  }));
  if (S.admin) loadMail().catch(e => { document.getElementById('mailCard').innerHTML = `<p class="err">${esc(e.message)}</p>`; });
}

async function loadMail() {
  const { config: c } = await api('/api/web/mail'), card = document.getElementById('mailCard');
  if (!card) return;
  card.innerHTML = c ? `<div class="row"><span><b>${esc(c.fromName)}</b> <span class="muted">&lt;${esc(c.from)}&gt;</span><br><span class="muted">über ${esc(c.host)}, Port ${c.port}</span></span>
        <span class="actions"><button class="btn" id="mailEdit">Ändern</button><button class="btn danger" id="mailOff">Abschalten</button></span></div>
      <form class="actions" id="mailTest"><input name="to" required placeholder="Testmail an …" value="${esc(S.email)}" aria-label="Empfänger der Testmail" style="flex:1;max-width:280px"><button class="btn">Testmail senden</button></form><p id="mailMsg" aria-live="polite"></p>`
    : `<p class="muted">Damit verschickt Garage Links für vergessene Passwörter, Einladungen an neue Benutzer und Hinweise auf Änderungen am Konto. Ohne Mailserver gibt es auf der Anmeldeseite kein „Passwort vergessen“.</p>
      <div class="actions"><button class="btn primary" id="mailEdit">Mailserver einrichten</button></div>`;
  document.getElementById('mailEdit').addEventListener('click', () => editMail(c));
  const off = document.getElementById('mailOff');
  off?.addEventListener('click', async () => { if (!off.dataset.sure) { off.dataset.sure = '1'; off.textContent = 'Wirklich?'; return; } await api('/api/web/mail', { method: 'DELETE' }); loadMail(); });
  document.getElementById('mailTest')?.addEventListener('submit', async e => {
    e.preventDefault();
    const msg = (t, cls) => { const m = document.getElementById('mailMsg'); m.className = cls; m.textContent = t; }, b = e.target.querySelector('.btn');
    b.disabled = true; msg('Wird verschickt …', 'muted');
    try { msg((await post('/api/web/mail/test', { email: e.target.elements.to.value })).message + ' Bitte im Postfach nachsehen.', 'ok'); } catch (err) { msg(err.message, 'err'); }
    b.disabled = false;
  });
}

function editMail(c) {
  formDialog({
    title: 'Mailserver', rec: { security: 'starttls', port: 587, fromName: 'Garage', ...c, password: '' },
    fields: [
      field('host', 'Server (SMTP)', 'text', { req: true, wide: true, hint: 'z. B. mail.gmx.net' }),
      field('security', 'Verschlüsselung', 'select', { req: true, opts: Object.keys(MAIL_SECURITY), texts: MAIL_SECURITY }), field('port', 'Port', 'int', { req: true }),
      field('username', 'Benutzername', 'text', { hint: 'Meist die Mailadresse des Kontos.' }), field('password', 'Passwort', 'password', { auto: 'new-password', hint: c?.username ? 'Leer lassen = unverändert.' : 'Bei Konten mit Zwei-Faktor-Anmeldung ein App-Passwort.' }),
      field('from', 'Absenderadresse', 'text', { req: true, hint: 'Muss zum Konto gehören.' }), field('fromName', 'Absendername'),
    ],
    changed: (form, name, x) => { if (name === 'security' && ['587', '465', '25'].includes(x.port)) form.elements.port.value = { starttls: 587, ssl: 465, none: 25 }[x.security]; },
    save: x => post('/api/web/mail', { ...x, password: x.password || (c?.username ? KEEP : '') }), done: () => toast('Gespeichert. Am besten gleich eine Testmail senden.'),
  });
}
