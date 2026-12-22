// Garage – GPX-Dateien als Fahrten übernehmen: Vorschläge vom Server, Kilometerstände und Orte prüfen.
'use strict';

const gpxAsk = extra => ({ vehicleId: imp.vehicle, data: imp.data, gap: imp.gap, ...extra });
async function loadGpx() {
  const mine = imp;
  Object.assign(mine, { trips: null, error: '' });
  render();
  try { mine.trips = (await post('/api/web/trips/gpx/preview', gpxAsk())).trips.map(t => ({ ...t, take: !t.known })); } catch (e) { mine.error = e.message; }
  if (imp === mine && route.view === 'import') render();
}

function viewGpx() {
  const v = vehicle(imp.vehicle), n = imp.trips?.filter(t => t.take).length || 0;
  const cards = (imp.trips || []).map((t, i) => {
    const inp = (key, label, num) => `<label>${label}<input data-gpx="${i}" data-key="${key}" ${num ? 'inputmode="numeric"' : ''} value="${esc(t[key])}"></label>`;
    return `<section class="card gpx${t.take ? ' on' : ''}"><label class="check"><input type="checkbox" data-take="${i}" ${t.take ? 'checked' : ''}><b>${dateTime(t.start)} – ${clock(t.end)}</b> <span class="muted">${nf(t.distance)} ${dist(v)} laut Datei</span></label>
      ${t.known ? '<p class="warn">In dieser Zeit gibt es schon eine Fahrt.</p>' : ''}
      <div class="fields">${inp('startKm', `${dist(v)} bei Abfahrt`, true)}${inp('endKm', `${dist(v)} bei Ankunft`, true)}${inp('startPlace', 'Von')}${inp('endPlace', 'Nach')}${inp('driver', 'Fahrer')}</div></section>`;
  }).join('');
  return `<div class="card"><div class="imp-head"><div><span class="muted">Datei</span><b>${esc(imp.name)}</b></div>
      <label>Neue Fahrt ab einer Pause von<select id="gpxGap">${[10, 20, 30, 60, 120].map(m => `<option value="${m}" ${m === imp.gap ? 'selected' : ''}>${m} Minuten</option>`).join('')}</select></label>
      <label>Fahrzeug<select id="gpxVehicle">${vehicleOptions(imp.vehicle)}</select></label><button class="btn" id="impNew">Andere Datei</button></div>
      ${imp.error ? `<p class="err">${esc(imp.error)}</p>` : imp.trips ? '<p class="muted">Kilometerstände sind aus den Fahrten davor und danach vorgeschlagen, bekannte Orte aus Ihren eigenen Fahrten. Bitte prüfen.</p>' : '<p class="muted">Wird gelesen …</p>'}</div>
    ${cards}${imp.trips ? `<div class="imp-foot"><b>${nf(n)} ausgewählt</b><span class="err" id="impErr" aria-live="polite"></span><button class="btn primary" id="gpxSave" ${n ? '' : 'disabled'}>Übernehmen</button></div>` : ''}`;
}

function bindGpx() {
  const $ = id => document.getElementById(id);
  $('gpxGap').addEventListener('change', e => { imp.gap = +e.target.value; loadGpx(); });
  $('gpxVehicle').addEventListener('change', e => { imp.vehicle = e.target.value; store.set('imp.veh', imp.vehicle); loadGpx(); });
  document.querySelectorAll('[data-take]').forEach(x => x.addEventListener('change', () => { imp.trips[+x.dataset.take].take = x.checked; render(); }));
  document.querySelectorAll('[data-gpx]').forEach(x => x.addEventListener('change', () => { imp.trips[+x.dataset.gpx][x.dataset.key] = x.value; }));
  $('gpxSave')?.addEventListener('click', async e => {
    const trips = imp.trips.filter(t => t.take).map(({ take, ...t }) => ({ ...t, startKm: parseNum(t.startKm), endKm: parseNum(t.endKm) }));
    const bad = trips.find(t => !(t.endKm > t.startKm));
    if (bad) { $('impErr').textContent = `Fahrt vom ${date(bad.start)}: Die Ankunft muss höher sein als die Abfahrt.`; return; }
    e.target.disabled = true;
    try { const r = await post('/api/web/trips/gpx', gpxAsk({ trips })); imp = { done: r.message, undone: true }; await reload(); }
    catch (err) { $('impErr').textContent = err.message; e.target.disabled = false; }
  });
}
