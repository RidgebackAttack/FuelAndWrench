// Garage – Eigenes Konto (Profilbild, Mailadresse, Passwort) und, für Verwalter, der Mailversand.
'use strict';

const MAIL_SECURITY = { starttls: 'STARTTLS (meist Port 587)', ssl: 'SSL/TLS (meist Port 465)', none: 'keine (nur im eigenen Netz)' };

/** Rundes Profilbild, ohne Bild der Anfangsbuchstabe; [src] = Adresse oder null. */
const avatar = (name, src) => `<span class="avatar">${src ? `<img src="${src}" alt="">` : esc(name[0].toUpperCase())}</span>`;
const myAvatar = () => avatar(S.user, S.photo && `/api/web/account/photo?v=${S.photo}`);

/** Foto wählen, im runden Rahmen zurechtschieben, als kleines Bild speichern. */
async function editAvatar(file) {
  const img = await openImage(file), p = { thumb: '0,0,1' }, url = URL.createObjectURL(file);
  new FormDialog({
    title: 'Profilbild', rec: {}, fields: [field('photo', '', 'custom', { wide: true, mount: box => {
      box.innerHTML = `<div class="crop round"><div class="frame"><img src="${url}" alt="" draggable="false" style="${posStyle(p.thumb)}"></div>
        <input type="range" min="1" max="5" step="0.05" value="1" data-zoom="thumb" aria-label="Zoom"></div><p class="hint">Bild im Rahmen verschieben, mit dem Regler vergrößern.</p>`;
      bindCrop(box.querySelector('.frame'), p, 'thumb', box);
      return () => undefined;
    } })],
    save: async () => {
      // Sichtbarer Ausschnitt: Quadrat aus der kurzen Seite, um den Zoom verkleinert und verschoben
      const { x, y, zoom } = parsePos(p.thumb), side = Math.min(img.width, img.height) / zoom, w = side / img.width, h = side / img.height;
      return api('/api/web/account/photo', { method: 'POST', body: await toJpeg(img, 320, { x: (1 - w) * (1 - x) / 2, y: (1 - h) * (1 - y) / 2, w, h }), headers: BINARY });
    }, done: r => { URL.revokeObjectURL(url); toast(r.message); },
  });
}

function bindAccount() {
  document.getElementById('myPhoto').addEventListener('change', e => { const f = e.target.files[0]; e.target.value = ''; if (f) editAvatar(f).catch(x => toast(x.message)); });
  document.getElementById('noPhoto')?.addEventListener('click', async () => { const r = await api('/api/web/account/photo', { method: 'DELETE' }); await reload(); toast(r.message); });
  document.getElementById('myMail').addEventListener('click', () => new FormDialog({
    title: 'Mailadresse', rec: { email: S.email || '' }, fields: [field('email', 'Mailadresse', 'text', { wide: true, hint: 'Für vergessene Passwörter und Hinweise auf Änderungen am Konto. Leer lassen, um sie zu entfernen.' })],
    save: x => post('/api/web/account/email', { email: x.email }), done: r => toast(r.message),
  }));
  document.getElementById('myPassword')?.addEventListener('click', () => new FormDialog({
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
  new FormDialog({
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
