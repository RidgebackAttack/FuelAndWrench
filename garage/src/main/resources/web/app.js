// Garage – Weboberfläche. Liest den Bestand über /api/web/state; Verbrauch und Erinnerungen rechnet der
// Server mit demselben Code wie die App. Hier: Navigation, Kopf mit Fotos, Zeichnen und Nachsehen nach Neuem.
'use strict';

// ---------------- Navigation ----------------
function parseHash() {
  const p = location.hash.replace(/^#\/?/, '').split('/');
  if (p[0] === 'v' && p[1]) route = { v: decodeURIComponent(p[1]), view: p[2] || 'uebersicht' };
  else if (globals().some(g => g[0] === p[0])) route = { v: null, view: p[0] };
  else {
    const first = vehicles()[0];
    route = first ? { v: first.id, view: 'uebersicht' } : { v: null, view: 'einstellungen' };
  }
}
const href = (v, view) => v ? `#/v/${encodeURIComponent(v)}/${view}` : `#/${view}`;

function renderSidebar() {
  const open = new Set(store.get('open', route.v ? [route.v] : []));
  if (route.v) open.add(route.v);
  document.getElementById('vehicles').innerHTML = vehicles().map(v => {
    const exp = open.has(v.id);
    const bike = v.vehicleType === 'Motorrad';
    const photo = photos(v)[0];
    const thumb = photo ? `<span class="thumb"><img src="${fileUrl('photos', photo.name)}" alt="" style="${posStyle(photo.thumb)}"></span>` : `<span class="thumb">${svg(bike ? ICON.bike : ICON.car)}</span>`;
    return `<div class="veh-item${v.archived ? ' archived' : ''}"><button class="veh${route.v === v.id ? ' on' : ''}" aria-expanded="${exp}" data-veh="${esc(v.id)}">
        <span class="chev">${svg(ICON.chev, 14)}</span>${thumb}
        <span>${esc(v.name || 'Fahrzeug')}</span>${v.archived ? '<span class="pill">archiviert</span>' : ''}</button>
      <div class="cats" ${exp ? '' : 'hidden'}>${CATS.map(([k, t]) =>
        `<a class="cat${route.v === v.id && route.view === k ? ' on' : ''}" href="${href(v.id, k)}">${t}</a>`).join('')}</div></div>`;
  }).join('') + '<button type="button" class="cat add-veh" id="newVehicle">+ Fahrzeug</button>';
  document.getElementById('newVehicle').addEventListener('click', () => openVehicle());
  document.getElementById('navBottom').innerHTML = globals().map(([k, t, ic]) =>
    `<a class="cat${!route.v && route.view === k ? ' on' : ''}" href="${href(null, k)}">${svg(ic, 16)} ${t}</a>`).join('') +
    `<div class="who"><a href="${href(null, 'einstellungen')}" title="Mein Konto">${myAvatar()}<span>${esc(S.user)}</span></a><form method="post" action="/logout"><button class="link">Abmelden</button></form></div>${versionLine()}`;
  bindVersion();
  document.querySelectorAll('.veh').forEach(b => b.addEventListener('click', () => {
    const id = b.dataset.veh, now = b.getAttribute('aria-expanded') !== 'true';
    b.setAttribute('aria-expanded', String(now));
    b.nextElementSibling.hidden = !now;
    const set = new Set(store.get('open', []));
    now ? set.add(id) : set.delete(id);
    store.set('open', [...set]);
  }));
}

/** Fahrzeug an eine andere Stelle: gleich zeigen und speichern; schlägt das fehl, gilt wieder die alte Reihenfolge. */
async function moveVehicle(from, to) {
  const before = S.data.vehicles, order = vehicles().filter(v => !v.archived), ids = order.map(v => v.id);
  ids.splice(to > from ? to - 1 : to, 0, ...ids.splice(from, 1));
  S.data.vehicles = [...ids.map(vehicle), ...before.filter(v => !ids.includes(v.id))];
  renderSidebar();
  try {
    await post('/api/web/vehicles/order', { ids });
    await reload();
  } catch (e) {
    toast(e.message);
    S.data.vehicles = before;
    renderSidebar();
  }
}
new DragSort(document.getElementById('vehicles'), {
  items: '.veh-item:not(.archived)', handle: '.veh', picture: x => x.querySelector('.veh'), hold: 450, moved: moveVehicle,
});

// ---------------- Ablauf ----------------
const VIEWS = { uebersicht: viewOverview, steckbrief: viewSpecs, betankungen: viewRefuels, service: viewServices, reifen: viewTires, fahrtenbuch: viewTrips, kosten: viewCosts, dokumente: viewDocs, auswertung: viewVehicleStats };
const GVIEWS = { auswertung: viewStats, import: viewImport, benutzer: viewUsers, einstellungen: viewSettings };

/** Foto im Kopf: beginnt mit dem Hauptbild und wechselt mit jeder Ansicht, nicht beim bloßen Auffrischen. */
let photoTurn = { v: null, i: 0 };
function nextPhoto() {
  photoTurn = { v: route.v, i: photoTurn.v === route.v ? photoTurn.i + 1 : 0 };
}
/** Der Kopf bleibt beim Wechsel der Ansicht stehen: So gleiten Höhe und Foto, nur Text und Knöpfe sind neu. */
function renderHero(c, v, buttons) {
  if (!c.querySelector('.hero')) c.innerHTML = '<header class="hero"><div class="shots"></div><h1></h1></header><div id="view"></div>';
  const head = c.querySelector('.hero'), home = route.view === 'uebersicht';
  const plate = v.plate ? `<span class="plate">${esc(v.plate)}</span>` : '';
  const name = esc(v.name || 'Fahrzeug');
  head.classList.toggle('low', !home);
  head.querySelector('h1').innerHTML = (home ? `${name} ${plate}` : `<span class="crumb">${name} ${plate}</span>${CATS.find(x => x[0] === route.view)[1]}`) + `<span class="buttons">${buttons}</span>`;
  const list = photos(v);
  showPhoto(head.querySelector('.shots'), list[photoTurn.i % list.length]);
  const next = list[(photoTurn.i + 1) % list.length];
  if (next) new Image().src = fileUrl('photos', next.name);   // schon laden, damit der nächste Wechsel sofort beginnt
}

/** Neues Foto über das alte blenden; das alte bleibt darunter stehen, bis das neue ganz da ist. */
async function showPhoto(box, p) {
  const wanted = p?.name || '';
  if (box.dataset.shown === wanted) return;
  const first = box.dataset.shown === undefined;
  box.dataset.shown = wanted;
  const old = [...box.children];
  const clear = () => old.forEach(x => x.remove());
  if (!p) {   // Fahrzeug ohne Foto: die Landschaft dahinter wird sichtbar
    old.forEach(x => x.classList.remove('in'));
    return void setTimeout(clear, FADE);
  }
  const img = new Image();
  img.alt = '';
  img.src = fileUrl('photos', p.name);
  img.style.cssText = posStyle(p.large);
  try { await img.decode(); } catch { if (!first) clear(); return; }
  if (box.dataset.shown !== wanted) return;   // inzwischen weitergeklickt
  box.append(img);
  img.getBoundingClientRect();                // Ausgangszustand festhalten, sonst entfällt die Überblendung
  img.classList.add('in');
  setTimeout(clear, FADE);
}
const FADE = 1200;   // wie die Dauer in app.css

function render() {
  renderSidebar();
  renderSync();
  const c = document.getElementById('content');
  const v = route.v && vehicle(route.v);
  if (v && !v.deleted) {
    if (!VIEWS[route.view]) route.view = 'uebersicht';
    const home = route.view === 'uebersicht';
    const kind = home ? 'refuel' : Object.keys(FORMS).find(k => FORMS[k].view === route.view);
    const change = route.view === 'reifen' && of(S.data.tireSets, v.id).length ? '<button class="btn soft" data-tire="change">Radwechsel</button>' : '';
    const special = { uebersicht: ['vehicle', 'Bearbeiten', 'soft'], steckbrief: ['specs', 'Bearbeiten', 'primary'], dokumente: ['document', '+ Dokument', 'primary'] }[route.view];
    const add = change + (special ? `<button class="btn ${special[2]}" data-open="${special[0]}">${special[1]}</button>` : '') + (kind ? `<button class="btn primary new" data-new="${kind}">+ ${FORMS[kind].title}</button>` : '');
    renderHero(c, v, exportButton() + add);
    document.getElementById('view').innerHTML = VIEWS[route.view](v);
    if (home) bindOverview();
    if (route.view === 'steckbrief') bindSpecs();
    if (route.view === 'reifen') bindTires(v);
    if (route.view === 'dokumente') bindDocs(v);
    if (route.view === 'auswertung') bindStats();
    document.querySelector('[data-open]')?.addEventListener('click', e => ({ vehicle: () => openVehicle(v.id), specs: () => editSpecs(v), document: () => editDocument(v) })[e.currentTarget.dataset.open]());
  } else {
    const g = globals().find(x => x[0] === route.view) || globals().at(-1);
    const buttons = { auswertung: exportButton(), benutzer: '<button class="btn primary" id="newUser">+ Benutzer</button>' }[g[0]];
    c.innerHTML = `<h1>${g[1]}${buttons ? `<span class="buttons">${buttons}</span>` : ''}</h1><div id="view">${GVIEWS[g[0]]()}</div>`;
    if (g[0] === 'auswertung') bindStats();
    if (g[0] === 'einstellungen') bindSettings();
    if (g[0] === 'import') bindImport();
    if (g[0] === 'benutzer') bindUsers();
  }
  bindTables();
  document.getElementById('export')?.addEventListener('click', () => openExport(v || null, route.view));
  document.querySelectorAll('[data-new]').forEach(b => b.addEventListener('click', () => openForm(b.dataset.new, null)));
  if (v) bindReminders(v);
  if (mapObj && !document.getElementById('map')?.contains(mapObj.getContainer())) { mapObj.remove(); mapObj = null; }
  if (route.view === 'fahrtenbuch') { showRoute(); bindGaps(v); }
  // Nur die Tabelle neu: Das Suchfeld bleibt stehen, sonst bricht die Wischeingabe am Handy ab
  document.getElementById('q')?.addEventListener('input', e => {
    store.set('q.ref', e.target.value);
    document.getElementById('refuels').innerHTML = refuelTable(v);
    bindTables();
  });
}

// ---------------- Abgleich-Anzeige ----------------
/** Wie in der App: drehende Pfeile, grüner Haken, solange es klappt, rotes Dreieck nach einem Fehler. */
let syncDoneUntil = 0;
function renderSync() {
  const nc = S.sync.nextcloud;
  const b = document.getElementById('sync'), line = document.getElementById('syncLine');
  b.hidden = !nc;
  const failed = nc && !nc.running && nc.lastSync > 0 && !nc.lastOk;
  const ok = nc && !nc.running && nc.lastSync > 0 && nc.lastOk;
  b.className = 'sync' + (nc?.running ? ' running' : '') + (failed ? ' failed' : '');
  b.title = !nc ? '' : nc.running ? 'Abgleich läuft' : 'Jetzt mit Nextcloud abgleichen' + (nc.lastSync ? ` (zuletzt ${dateTime(nc.lastSync)})` : '');
  b.setAttribute('aria-label', b.title);
  if (!b.firstChild) b.innerHTML = `<span class="arrows">${svg(ICON.sync, 22)}</span><span class="badge" hidden></span>`;
  const badge = b.querySelector('.badge');
  badge.hidden = !ok && !failed;
  badge.className = 'badge ' + (ok ? 'ok' : 'bad');
  badge.innerHTML = ok ? svg(ICON.check, 13) : failed ? svg(ICON.warn, 13) : '';
  const [text, cls] = !nc ? ['', ''] : nc.running ? ['Gleicht mit Nextcloud ab …', ''] : failed ? [nc.lastMessage, 'err']
    : Date.now() < syncDoneUntil ? ['Mit Nextcloud abgeglichen', 'ok'] : ['', ''];
  line.className = 'sync-line ' + cls;
  if (line.textContent !== text) line.textContent = text;
  const st = document.getElementById('ncStatus');
  if (st) {
    st.className = nc?.running || !nc ? 'muted' : nc.lastOk ? 'ok' : 'err';
    st.textContent = !nc ? 'Noch nicht eingerichtet.' : nc.running ? 'Abgleich läuft …'
      : nc.lastSync ? `${nc.lastMessage} · ${dateTime(nc.lastSync)}` : 'Noch nicht abgeglichen.';
  }
}

/** Zustand holen; gibt es neue Daten (z. B. von einem Gerät), die Ansicht auffrischen – nie mitten in einer Eingabe. */
async function refreshSync() {
  const before = S.sync;
  const now = await api('/api/web/sync-state');
  const editing = document.querySelector('.overlay, .map.full, .sorting') || document.activeElement?.matches('input, select') || route.view === 'einstellungen';
  if (before.nextcloud?.running && now.nextcloud && !now.nextcloud.running && now.nextcloud.lastOk) syncDoneUntil = Date.now() + 5000;
  if ((now.seq !== S.sync.seq || now.files !== S.sync.files) && !editing) return reload();
  // Zähler nur beim Neuladen übernehmen, sonst ginge der Hinweis auf neue Daten verloren
  S.sync.nextcloud = now.nextcloud;
  renderSync();
}
async function syncLoop() {
  if (!document.hidden) { try { await refreshSync(); } catch { /* beim nächsten Mal */ } }
  setTimeout(syncLoop, S.sync.nextcloud?.running || Date.now() < syncDoneUntil ? 1000 : 10000);
}
document.getElementById('sync').addEventListener('click', async () => {
  if (S.sync.nextcloud.running) return;
  S.sync.nextcloud.running = true;
  renderSync();
  try {
    const r = await post('/api/web/nextcloud/sync');
    if (r.ok) { syncDoneUntil = Date.now() + 5000; setTimeout(renderSync, 5100); }
  } catch { /* der Grund steht im Zustand */ }
  await refreshSync().catch(() => { S.sync.nextcloud.running = false; renderSync(); });
});

async function reload() {
  const next = await api('/api/web/state');
  // Server inzwischen aktualisiert: Diese Seite ist noch die alte und passt nicht mehr zu seinen Daten
  if (next.version !== S.version) return location.reload();
  S = next;
  render();
}

/** Seitenleiste auf schmalen Bildschirmen auf- oder zuklappen. */
function toggleMenu(open) {
  document.getElementById('sidebar').classList.toggle('open', open);
  document.getElementById('menuToggle').setAttribute('aria-expanded', String(open));
}
document.getElementById('menuToggle').addEventListener('click', () => toggleMenu(!document.getElementById('sidebar').classList.contains('open')));
window.addEventListener('hashchange', () => { parseHash(); nextPhoto(); drawn = {}; render(); toggleMenu(false); });

(async () => {
  try {
    S = await api('/api/web/state');
    parseHash();
    nextPhoto();
    render();
    setTimeout(syncLoop, 3000);
  } catch (e) {
    if (e.message !== 'abgemeldet') document.getElementById('content').innerHTML = `<p class="err">${esc(e.message)}</p>`;
  }
})();
