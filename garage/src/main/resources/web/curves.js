// Verlauf einer Fahrt: Geschwindigkeit und Motorwerte als Kurven unter der Karte.
// Nutzt die Hilfen aus base.js.
'use strict';

/** Runde Hilfslinien für die senkrechte Achse, höchstens [most] über dem Anfang; [first]–[last] ist immer zu sehen – wie in der App (ChartAxis). */
function chartAxis(min, max, most, [first, last]) {
  const top = Math.max(last, max) - first, step = [5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000].find(s => top <= s * most) || Math.floor(top / most);
  const from = min < first ? Math.floor(min / step) * step : first, to = first + Math.max(top + 1, Math.round(top * 1.05)), lines = [];
  for (let s = from; s <= to; s += step) lines.push(s);
  return { from, to, lines };
}

/** Wert zum Zeitpunkt t in Abschnitten aus [Zeitpunkt, Wert]; null, wo nicht gemessen wurde. */
function valueAt(sections, t) {
  const part = sections.find(p => p[0][0] <= t && t <= p.at(-1)[0]);
  if (!part) return null;
  const i = part.findIndex(p => p[0] >= t), [tb, b] = part[i];
  if (tb === t) return b;
  const [ta, a] = part[i - 1];
  return Math.round(a + (b - a) * (t - ta) / (tb - ta));
}

/** Stelle der Strecke zum Zeitpunkt t; in einer Pause der nähere Rand. */
function placeAt(sections, t) {
  const part = sections.find(p => p[0].t <= t && t <= p.at(-1).t);
  if (!part) return sections.flatMap(p => [p[0], p.at(-1)]).reduce((a, b) => Math.abs(b.t - t) < Math.abs(a.t - t) ? b : a);
  const i = part.findIndex(p => p.t >= t), b = part[i];
  if (b.t === t) return b;
  const a = part[i - 1], f = (t - a.t) / (b.t - a.t), mid = (x, y) => x + (y - x) * f;
  return { at: [mid(a.at[0], b.at[0]), mid(a.at[1], b.at[1])], t, kmh: Math.round(mid(a.kmh, b.kmh)) };
}

/** Kühlmittel und Öl teilen sich auf Wunsch ein Feld. */
const isTemperature = c => c.key === 'coolant' || c.key === 'oil';
/** Name und Farbe vor den Kennwerten: Mehrere Werte haben dieselbe Einheit. */
const isNamed = c => c.key !== 'speed' && c.key !== 'rpm';

/** Wann die Seite zuletzt geblättert wurde. */
let scrolledAt = 0;
addEventListener('scroll', e => { scrolledAt = e.timeStamp; }, { passive: true });

/** Kleinster Ausschnitt des Verlaufs und die Länge, unter der Uhrzeiten Sekunden brauchen, in ms – wie in der App (TimeWindow). */
const MIN_WINDOW = 30000, SHORT_WINDOW = 300000;

/** Punkte [Zeitpunkt, Wert] im Ausschnitt, dazu je einer davor und danach: Die Linie läuft bis an den Rand. */
function pointsInside(points, w) {
  if (points[0][0] > w.to || points.at(-1)[0] < w.from) return [];
  const end = points.findIndex(p => p[0] >= w.to);
  return points.slice(Math.max(0, points.findLastIndex(p => p[0] <= w.from)), end < 0 ? undefined : end + 1);
}

/**
 * Verlauf unter der Karte: Die gewählten Kurven stehen mit eigener Achse untereinander über derselben Zeit, die beiden
 * Temperaturen auf Wunsch in einem gemeinsamen Feld. Zeigen, Antippen oder Pfeiltasten wählen einen Zeitpunkt, den auch die
 * Karte markiert. Mausrad, die Knöpfe und Tasten − und + oder zwei Finger vergrößern die Zeitachse aller Kurven, Ziehen mit
 * der Maus oder zwei Fingern verschiebt sie; [highlight] erfährt den Ausschnitt oder null.
 */
class CurveChart {
  /** Platz links für die Achse, rechts und unten für die Uhrzeiten. */
  static LEFT = 40;
  static RIGHT = 6;
  static FOOT = 20;

  constructor(box, map, speed, curves, highlight) {
    Object.assign(this, { box, map, speed, curves, highlight, chosen: null, lanes: [], width: 0 });
    this.points = speed.sections.flat();
    this.first = this.points[0].t;
    this.last = Math.max(this.first + 1, this.points.at(-1).t);
    this.from = this.first;                    // gezeigter Ausschnitt
    this.span = this.last - this.first;
    this.marker = L.circleMarker(this.points[0].at, { radius: 8, color: '#1b1b1f', weight: 3, fillColor: '#fff', fillOpacity: 1, interactive: false });
    this.joined = store.get('temperatures', 'joined') === 'joined';
    this.shown = curves.filter(c => store.get('curves', []).some(k => k === c.key || k === c.name));   // früher stand hier der Name
    if (!this.shown.length) this.shown = [curves[0]];
    this.build();
    this.bindButtons();
    this.bindWheel();
    this.bindPointers();
    this.bindKeys();
    // Zeichnet beim Beobachten zum ersten Mal; endet, sobald eine andere Fahrt oder Ansicht den Verlauf ersetzt
    const size = new ResizeObserver(() => this.box.isConnected ? this.draw() : size.disconnect());
    size.observe(this.svg);
  }

  build() {
    const n = this.curves.length, switches = `<div class="curves" style="--per-row:${n > 4 ? Math.ceil(n / 2) : n};--all:${n}">${this.curves.map(c => `<button type="button"><span>${esc(c.name)}</span><b>–</b></button>`).join('')}</div>`;
    this.box.hidden = false;
    this.box.innerHTML = `${n > 1 ? switches : ''}
    <div class="speed-line"><div class="speed-now"></div><button type="button" class="step" aria-label="Verlauf verkleinern">−</button><button type="button" class="step" aria-label="Verlauf vergrößern">+</button><button type="button" class="link" hidden>Ganze Fahrt</button><button type="button" class="link" hidden></button></div><svg tabindex="0" role="img"><g></g><g></g></svg>`;
    const all = s => [...this.box.querySelectorAll(s)];
    this.svg = this.box.querySelector('svg');
    [this.base, this.cursor] = this.svg.children;
    this.now = this.box.querySelector('.speed-now');
    this.buttons = all('.curves button');
    [this.whole, this.join] = all('.link');
    [this.less, this.more] = all('.step');
    this.less.disabled = true;
  }

  get zoomed() { return !this.whole.hidden; }
  get plot() { return this.width - CurveChart.LEFT - CurveChart.RIGHT; }
  x(ms) { return CurveChart.LEFT + this.plot * (ms - this.from) / this.span; }
  clock(ms) { return clock(ms, this.span < SHORT_WINDOW); }

  /** Felder: je Kurve eines, die Temperaturen auf Wunsch zusammen. */
  get sets() {
    const warm = this.shown.filter(isTemperature);
    return this.joined && warm.length > 1 ? [...this.shown.filter(c => !isTemperature(c)).map(c => [c]), warm] : this.shown.map(c => [c]);
  }

  /** Platz für die Kennwerte über einem Feld, je Kurve eine Zeile. */
  static factsHeight(set) { return 12 + 16 * set.length; }

  /** Ein Feld für die Kurven [set] mit Kennwerten, Hilfslinien und Halten ab Höhe [top]. */
  lane(set, top, height) {
    const { speed, from, span, width } = this, { LEFT, RIGHT } = CurveChart, [lead] = set;
    const values = set.flatMap(c => c.sections.flat()).map(p => p[1]), bottom = top + CurveChart.factsHeight(set) + height;
    const axis = chartAxis(values.reduce((a, b) => Math.min(a, b)), values.reduce((a, b) => Math.max(a, b)), height > 80 ? 5 : height > 56 ? 4 : 3, lead.axis);
    const y = s => bottom - (height - 4) * (s - axis.from) / (axis.to - axis.from);
    const grid = axis.lines.map(s => `<line x1="${LEFT}" x2="${width - RIGHT}" y1="${y(s)}" y2="${y(s)}"/><text x="${LEFT - 7}" y="${y(s) + 4}" text-anchor="end">${nf(s / lead.divisor, Math.min(1, lead.digits))}</text>`);
    const facts = set.map((c, i) => {
      const line = c.facts.join(' · '), at = top + 18 + 16 * i;
      return isNamed(c) ? `<circle class="dot ${c.key}" cx="4" cy="${at - 4}" r="4"/><text x="14" y="${at}">${esc(c.name + ': ' + line)}</text>` : `<text x="0" y="${at}">${esc(line)}</text>`;
    });
    // Die Höhe bestimmt die Geschwindigkeit und damit die Farbe – wie auf der Karte
    const gradient = c => c.colors ? `<linearGradient id="speed-colors" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="${y(c.colors[0])}" y2="${y(c.colors[1])}">${speed.colors.map((c, i, a) => `<stop offset="${i / (a.length - 1)}" stop-color="${c}"/>`).join('')}</linearGradient>` : '';
    const lines = c => c.sections.map(s => `<polyline${c.colors ? ' stroke="url(#speed-colors)"' : ` class="${c.key}"`} points="${pointsInside(s, { from, to: from + span }).map(p => `${this.x(p[0]).toFixed(1)},${y(p[1]).toFixed(1)}`).join(' ')}"/>`);
    // Halte als Balken auf der Grundlinie, so lang wie die Standzeit
    const stops = speed.stops.map(s => `<rect x="${this.x(s.from)}" y="${bottom - 2.5}" width="${Math.max(2, this.x(s.to) - this.x(s.from))}" height="5"/>`);
    return { set, y, bottom, svg: [...facts, ...set.map(gradient), ...grid, '<g clip-path="url(#curve-area)">', ...set.flatMap(lines), ...stops, '</g>'].join('') };
  }

  draw() {
    this.width = this.svg.clientWidth;
    const { sets, shown, joined, svg, from, span } = this, { LEFT, FOOT } = CurveChart;
    const height = [100, 76, 62][sets.length - 1] ?? 52, all = sets.reduce((sum, set) => sum + CurveChart.factsHeight(set) + height, FOOT);
    this.join.hidden = shown.filter(isTemperature).length < 2;
    this.join.textContent = joined ? 'Temperaturen trennen' : 'Temperaturen vereinen';
    svg.setAttribute('height', all);
    svg.setAttribute('aria-label', shown.map(c => c.name).join(', ') + ' im Verlauf der Fahrt');
    this.lanes = sets.reduce((done, set) => [...done, this.lane(set, done.at(-1)?.bottom ?? 0, height)], []);
    const times = [[0, 'start'], [0.5, 'middle'], [1, 'end']].map(([f, a]) => `<text x="${this.x(from + span * f)}" y="${all - 3}" text-anchor="${a}">${this.clock(from + span * f)}</text>`);
    this.base.innerHTML = `<clipPath id="curve-area"><rect x="${LEFT - 1}" y="0" width="${Math.max(0, this.plot + 2)}" height="${all}"/></clipPath>` + this.lanes.map(l => l.svg).join('') + times.join('');
    this.buttons.forEach((b, i) => b.setAttribute('aria-pressed', shown.includes(this.curves[i])));
    this.mark();
    // Die große Karte endet über dem Verlauf
    this.box.parentElement.style.setProperty('--speed', this.box.offsetHeight + 'px');
    this.map.invalidateSize({ animate: false });
  }

  /** Gewählten Zeitpunkt anzeigen, sofern es einen gibt: Werte aller Kurven, eine Linie durch die gezeigten. */
  mark() {
    const { chosen, curves, lanes } = this;
    this.cursor.innerHTML = '';
    if (!chosen) {
      this.buttons.forEach(b => { b.lastChild.textContent = '–'; });
      this.now.innerHTML = `<span class="muted">${matchMedia('(pointer: coarse)').matches ? 'Antippen · mit 2 Fingern zoomen' : 'Zeigen · mit dem Mausrad zoomen'}</span>`;
      return;
    }
    const { t } = chosen, stop = chosen.kmh ? null : this.speed.stops.find(s => s.from <= t && t <= s.to);
    const values = curves.map(c => valueAt(c.sections, t)), text = curves.map((c, i) => values[i] == null ? '–' : `${nf(values[i] / c.divisor, c.digits)} ${c.unit}`);
    this.buttons.forEach((b, i) => { b.lastChild.textContent = text[i]; });
    this.now.innerHTML = `${curves.length > 1 ? '' : `<b>${text[0]}</b> `}<span class="muted">um ${this.clock(t)}${stop ? ' · ' + esc(stop.text) : ''}</span>`;
    if (t < this.from || t > this.from + this.span) return;
    this.cursor.innerHTML = `<line class="cursor" x1="${this.x(t)}" x2="${this.x(t)}" y1="${CurveChart.factsHeight(lanes[0].set) - 5}" y2="${lanes.at(-1).bottom}"/>` + lanes.flatMap(l => l.set.map(c => {
      const value = values[curves.indexOf(c)];
      return value == null ? '' : `<circle class="${isNamed(c) ? c.key : ''}" cx="${this.x(t)}" cy="${l.y(value)}" r="5"/>`;
    })).join('');
  }

  choose(p) {
    this.chosen = p;
    if (p) this.marker.setLatLng(p.at).addTo(this.map); else this.marker.remove();
    this.mark();
  }

  chooseStop(stop) { this.choose(this.points.find(p => p.t === stop.from)); }

  /** Stelle im Ausschnitt, 0–1. */
  part(px) { return Math.min(1, Math.max(0, (px - this.svg.getBoundingClientRect().left - CurveChart.LEFT) / this.plot)); }
  pick(e) { this.choose(placeAt(this.speed.sections, this.from + Math.round(this.part(e.clientX) * this.span))); }

  /** Um [factor] vergrößern und um [px] Pixel schieben; der Zeitpunkt unter [at] (0–1) wandert mit (TimeWindow.zoom in der App). */
  zoom(factor, at, px = 0) {
    const { first, last } = this, t = this.from + (at - px / this.plot) * this.span, total = last - first;
    this.span = Math.min(total, Math.max(Math.min(MIN_WINDOW, total), this.span / factor));
    this.from = Math.min(last - this.span, Math.max(first, t - at * this.span));
    this.whole.hidden = this.less.disabled = this.span >= total;
    this.more.disabled = this.span <= MIN_WINDOW;
    this.svg.classList.toggle('section', this.zoomed);
    this.draw();
    this.highlight(this.zoomed ? { from: this.from, to: this.from + this.span } : null);
  }

  showAll() { this.zoom(0, 0); }

  /** Schrittweise vergrößern: um den gewählten Zeitpunkt, sonst um die Mitte. */
  step(factor) {
    const at = this.chosen ? (this.chosen.t - this.from) / this.span : -1;
    this.zoom(factor, at >= 0 && at <= 1 ? at : 0.5);
  }

  bindButtons() {
    this.less.addEventListener('click', () => this.step(1 / 1.6));
    this.more.addEventListener('click', () => this.step(1.6));
    this.whole.addEventListener('click', () => this.showAll());
    // Kurve zu- oder abschalten; eine bleibt immer stehen
    this.buttons.forEach((b, i) => b.addEventListener('click', () => {
      const next = this.curves.filter((c, k) => this.shown.includes(c) !== (k === i));
      if (!next.length) return;
      this.shown = next;
      store.set('curves', next.map(c => c.key));
      this.draw();
    }));
    this.join.addEventListener('click', () => {
      this.joined = !this.joined;
      store.set('temperatures', this.joined ? 'joined' : 'apart');
      this.draw();
    });
  }

  bindWheel() {
    this.svg.addEventListener('wheel', e => {
      // Ganze Fahrt: Nach unten blättert das Mausrad die Seite, und wer gerade blättert, bleibt hier nicht hängen
      if (!this.zoomed && !e.ctrlKey && (e.deltaY >= 0 || e.timeStamp - scrolledAt < 300)) return;
      e.preventDefault();
      const step = e.deltaY * (e.deltaMode ? 33 : 1);
      this.zoom(Math.exp(-Math.min(60, Math.max(-60, step)) / 200), this.part(e.clientX));
    }, { passive: false });
  }

  /**
   * Ein Finger oder der Mauszeiger wählt den Zeitpunkt. Die gedrückte Maus schiebt den Ausschnitt, der zweite Finger macht
   * aus dem Wählen Vergrößern und Schieben. Doppelt getippt: ganze Fahrt
   * (dblclick meldet der Browser hier nicht, weil sich das Bild beim Drücken ändert).
   */
  bindPointers() {
    const fingers = new Map();
    let before = null, moving = false, tap = { at: 0, x: 0 };
    const spread = () => {
      const [a, b] = [...fingers.values()];
      return { size: Math.max(20, Math.hypot(a.x - b.x, a.y - b.y)), center: (a.x + b.x) / 2 };
    };
    this.svg.addEventListener('pointerdown', e => {
      fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      this.svg.setPointerCapture(e.pointerId);
      if (fingers.size === 1) {
        before = this.chosen;
        moving = e.pointerType === 'mouse' && this.zoomed;
        this.pick(e);
        const again = e.timeStamp - tap.at < 350 && Math.abs(e.clientX - tap.x) < 30;
        tap = { at: again ? 0 : e.timeStamp, x: e.clientX };
        if (again) this.showAll();
      } else if (!moving) {
        moving = true;
        this.choose(before);
      }
    });
    this.svg.addEventListener('pointermove', e => {
      const finger = fingers.get(e.pointerId);
      if (!moving) { this.pick(e); return; }
      if (!finger) return;
      const old = fingers.size === 2 ? spread() : null, dx = e.clientX - finger.x;
      Object.assign(finger, { x: e.clientX, y: e.clientY });
      if (old) { const next = spread(); this.zoom(next.size / old.size, this.part(next.center), next.center - old.center); }
      else if (e.pointerType === 'mouse') this.zoom(1, 0, dx);
    });
    for (const end of ['pointerup', 'pointercancel']) this.svg.addEventListener(end, e => {
      fingers.delete(e.pointerId);
      if (!fingers.size) moving = false;
    });
  }

  bindKeys() {
    this.svg.addEventListener('keydown', e => {
      const { points } = this, t = this.chosen?.t;
      const view = { '+': () => this.step(1.6), '-': () => this.step(1 / 1.6), 0: () => this.showAll() }[e.key];
      const next = { ArrowLeft: () => points.findLast(p => p.t < t), ArrowRight: () => points.find(p => p.t > (t ?? 0)) }[e.key];
      if (e.ctrlKey || e.metaKey || !(view || next)) return;   // Strg mit + und − gehört dem Browser
      e.preventDefault();
      if (view) { view(); return; }
      this.choose(next() || this.chosen || points[0]);
      // Der Ausschnitt wandert mit
      const past = this.chosen.t - this.from, off = past < 0 ? past : Math.max(0, past - this.span);
      if (off) this.zoom(1, 0, -off / this.span * this.plot);
    });
  }
}
