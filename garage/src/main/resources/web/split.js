// Fahrt in zwei aufteilen: an einer Pause, die dabei herausfällt, oder an einer anderen Stelle der Strecke – wie in der App (TripSplit).
// Nutzt die Hilfen aus base.js, route.js und dialog.js.
'use strict';

/** Farben der beiden Fahrten. */
const SPLIT_COLORS = [ROUTE_COLORS[0], ROUTE_COLORS[2]];

/** Feld im Formular der Fahrt; Strecke und Pausen lädt es erst auf Klick. */
const splitField = (v, id) => field('split', '', 'custom', { mount: (box, ctx) => {
  box.innerHTML = '<div class="box"><span class="muted">An einer Pause, die dabei herausfällt, oder an einer anderen Stelle der Strecke.</span><div class="actions"><button type="button" class="btn">Fahrt aufteilen</button></div></div>';
  box.querySelector('.btn').addEventListener('click', async ({ target }) => {
    target.disabled = true;
    try { new TripSplit(box.firstChild, ctx, v, S.data.trips.find(t => t.id === id), await api(`/api/web/trips/${encodeURIComponent(id)}/split`)); }
    catch (err) { ctx.fail(err.message); target.disabled = false; }
  });
  return () => undefined;
} });

class TripSplit {
  /** [data]: Punkte mit Kilometerstand, Halte und bekannte Orte vom Server (SplitView). */
  constructor(box, ctx, v, trip, data) {
    Object.assign(this, { box, v, trip, data });
    const pauses = data.rests.filter(r => r.pause), longest = pauses.reduce((a, b) => a && a.to - a.from >= b.to - b.from ? a : b, null);
    const where = `<div class="fld wide"><label>Hier trennen<select>${pauses.map(p =>
      `<option value="${p.from}"${p === longest ? ' selected' : ''}>Pause ${clock(p.from)} – ${clock(p.to)} (${pauseLength(p.to - p.from)})</option>`).join('')}<option value="">Andere Stelle</option></select></label></div>`;
    box.innerHTML = `<b>Fahrt aufteilen</b><div class="grid">${pauses.length ? where : ''}
      <div class="fld wide" data-spot><label>Stelle auf der Strecke <b></b><input type="range" min="${data.from}" max="${data.to}" step="1000" value="${(data.from + data.to) / 2}"></label></div>
      <div class="fld wide"><label>Ort dazwischen<input data-place></label></div></div>
      <div class="map"></div><div class="halves"></div><div class="actions"><button type="button" class="btn">In diese zwei Fahrten aufteilen</button></div>`;
    [this.pause, this.spot, this.place] = ['select', '[type=range]', '[data-place]'].map(s => box.querySelector(s));
    this.drawMap();
    this.pause?.addEventListener('change', () => this.show());
    this.spot.addEventListener('input', () => this.show());
    // Ein selbst eingetragener Ort bleibt stehen
    this.place.addEventListener('input', () => { this.typed = true; this.show(); });
    this.place.addEventListener('keydown', e => { if (e.key === 'Enter') e.preventDefault(); });   // speicherte sonst die ungeteilte Fahrt
    box.querySelector('.btn').addEventListener('click', () => ctx.run(() => post('/api/web/trips/split', { id: trip.id, at: this.at, place: this.place.value })));
    this.show();
    box.scrollIntoView({ block: 'nearest' });
  }

  /** Gewählter Zeitpunkt: Beginn der Pause oder die Stelle am Regler. */
  get at() { return Number(this.pause?.value || this.spot.value); }

  /** Stelle der Strecke zum Zeitpunkt t mit dem Kilometerstand dort. */
  point(t) {
    const { points } = this.data, i = points.findIndex(p => p.t >= t), b = points[i];
    if (b.t === t) return b;
    const a = points[i - 1], f = (t - a.t) / (b.t - a.t), mid = (x, y) => x + (y - x) * f;
    return { at: a.at.map((x, k) => mid(x, b.at[k])), t, km: mid(a.km, b.km) };
  }

  /** Bekannter Ort im Umkreis von 300 Metern oder leer. */
  placeNear(at) {
    const far = p => L.latLng(at).distanceTo(p.at), near = this.data.places.filter(p => far(p) <= 300).sort((a, b) => far(a) - far(b));
    return near[0]?.name || '';
  }

  drawMap() {
    const all = this.data.points.map(p => p.at), map = L.map(this.box.querySelector('.map'), { scrollWheelZoom: false, dragging: !L.Browser.mobile });
    map.attributionControl.setPrefix(false);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' }).addTo(map);
    const line = (color, weight) => L.polyline(all, { color, weight, interactive: false }).addTo(map);
    line('#fff', 8);
    this.lines = SPLIT_COLORS.map(c => line(c, 5));
    const dot = (at, color) => L.circleMarker(at, { radius: 7, color: '#fff', weight: 2, fillColor: color, fillOpacity: 1, interactive: false }).addTo(map);
    dot(all[0], PIN.start);
    dot(all.at(-1), PIN.end);
    this.cut = dot(all[0], PIN.stop);
    map.fitBounds(L.latLngBounds(all), { padding: [24, 24], animate: false });
  }

  /** Beide Fahrten zur gewählten Stelle zeigen; steht das Fahrzeug dort, fällt die Standzeit heraus. */
  show() {
    const { trip, v, data: { points, rests }, at } = this, rest = rests.find(r => r.from <= at && at <= r.to);
    const end = this.point(rest ? rest.from : at), start = rest ? this.point(rest.to) : end, km = Math.round(end.km);
    this.box.querySelector('[data-spot]').hidden = !!this.pause?.value;
    this.box.querySelector('[data-spot] b').textContent = clock(at);
    if (!this.typed) this.place.value = this.placeNear(end.at);
    const place = this.place.value.trim();
    this.lines[0].setLatLngs([...points.filter(p => p.t < end.t), end].map(p => p.at));
    this.lines[1].setLatLngs([start, ...points.filter(p => p.t > start.t)].map(p => p.at));
    this.cut.setLatLng(end.at);
    const half = (color, from, to, way, a, b) => {
      const kept = rests.filter(r => r.pause && r.from >= from && r.to <= to).reduce((sum, r) => sum + r.to - r.from, 0);
      return `<div><i style="background:${color}"></i><p><b>${clock(from)} – ${clock(to)}</b><b>${trip.estimated ? '≈ ' : ''}${nf(way)} ${dist(v)}</b></p>
        <p>${esc(a || '–')} → ${esc(b || '–')}</p>${kept ? `<p class="muted">${pauseLength(kept)} Pause bleibt enthalten</p>` : ''}</div>`;
    };
    this.box.querySelector('.halves').innerHTML = half(SPLIT_COLORS[0], trip.startTime, end.t, km - trip.startKm, trip.startPlace, place)
      + (rest ? `<div class="muted">${rest.pause ? pauseLength(rest.to - rest.from) + ' Pause' : 'Halt ' + stopLength(rest.to - rest.from)} entfällt</div>` : '')
      + half(SPLIT_COLORS[1], start.t, trip.endTime, trip.endKm - km, place, trip.endPlace);
  }
}

const pauseLength = ms => minutesText(Math.floor(ms / 60000));
/** Dauer eines Halts: auf 5 s genau, ab einer Minute auf Minuten (RouteSpeed.duration in der App). */
const stopLength = ms => ms < 57500 ? `${Math.floor((ms + 2500) / 5000) * 5} s` : `${Math.round(ms / 60000)} min`;
