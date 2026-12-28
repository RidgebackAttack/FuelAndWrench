// Garage – Reihenfolge der Fahrzeuge: in der Seitenleiste ziehen, am Handy und Tablet dafür erst gedrückt halten.
// Nutzt die Hilfen aus base.js.
'use strict';

/** So lange liegt der Finger still, bis das Fahrzeug sich löst; davor gehört die Bewegung dem Scrollen. */
const HOLD_MS = 450, STILL_PX = 8, INDENT_PX = 24;

/** Macht die Einträge mit data-id in [box] verschiebbar; [save] bekommt ihre Kennungen in der neuen Reihenfolge. */
class VehicleDrag {
  constructor(box, save) {
    Object.assign(this, { box, save });
    box.addEventListener('pointerdown', e => this.press(e));
    // Solange gezogen wird, soll der Browser weder scrollen noch sein eigenes Menü zeigen oder das Foto ziehen
    box.addEventListener('touchmove', e => { if (this.ghost) e.preventDefault(); }, { passive: false });
    box.addEventListener('contextmenu', e => { if (this.ghost) e.preventDefault(); });
    box.addEventListener('dragstart', e => { if (e.target.closest('.veh')) e.preventDefault(); });
  }

  items() { return [...this.box.querySelectorAll('[data-id]')]; }

  press(e) {
    const item = e.target.closest('.veh')?.closest('[data-id]');
    if (!item || e.button || this.item || this.items().length < 2) return;
    Object.assign(this, { item, from: e, next: undefined, listening: new AbortController() });
    const mouse = e.pointerType === 'mouse';
    if (!mouse) this.timer = setTimeout(() => this.lift(), HOLD_MS);
    const on = (type, f) => window.addEventListener(type, f, { signal: this.listening.signal });
    const same = f => m => { if (m.pointerId === e.pointerId) f(m); };
    on('pointermove', same(m => {
      const far = Math.hypot(m.clientX - e.clientX, m.clientY - e.clientY) > STILL_PX;
      if (far && !this.ghost) mouse ? this.lift() : this.end();
      if (this.ghost) this.move(m);
    }));
    on('pointerup', same(() => this.drop()));
    on('pointercancel', same(() => this.end()));
    on('keydown', k => { if (k.key === 'Escape') this.end(); });
  }

  /** Ein Abbild folgt dem Zeiger, der Eintrag selbst bleibt blass an seinem Platz stehen. */
  lift() {
    const button = this.item.querySelector('.veh'), at = button.getBoundingClientRect();
    this.ghost = button.cloneNode(true);
    this.ghost.classList.add('ghost');
    this.ghost.setAttribute('aria-hidden', 'true');
    // Etwas eingerückt, damit die Linie an der neuen Stelle links daneben zu sehen bleibt
    Object.assign(this.ghost.style, { left: at.left + INDENT_PX + 'px', top: at.top + 'px', width: at.width - INDENT_PX + 'px' });
    document.body.append(this.ghost);
    this.item.classList.add('lifted');
    this.box.classList.add('sorting');
    navigator.vibrate?.(15);
  }

  /** Das Fahrzeug landet vor dem ersten Eintrag, dessen Mitte unter dem Zeiger liegt, sonst am Ende. */
  move(m) {
    this.ghost.style.transform = `translate(${m.clientX - this.from.clientX}px, ${m.clientY - this.from.clientY}px)`;
    const items = this.items();
    const next = items.find(x => { const r = x.getBoundingClientRect(); return m.clientY < r.top + r.height / 2; }) || null;
    if (next === this.next) return;
    this.next = next;
    const moved = this.order().some((id, i) => id !== items[i].dataset.id);
    items.forEach((x, i) => {
      x.classList.toggle('before', moved && x === next);
      x.classList.toggle('after', moved && !next && i === items.length - 1);
    });
    (next || items.at(-1)).querySelector('.veh').scrollIntoView({ block: 'nearest' });
  }

  /** Kennungen in der Reihenfolge, die das Loslassen jetzt ergäbe. */
  order() {
    const ids = this.items().map(x => x.dataset.id), id = this.item.dataset.id;
    if (this.next === undefined || this.next === this.item) return ids;
    const rest = ids.filter(x => x !== id);
    rest.splice(this.next ? rest.indexOf(this.next.dataset.id) : rest.length, 0, id);
    return rest;
  }

  drop() {
    const before = this.items().map(x => x.dataset.id), ids = this.ghost ? this.order() : before;
    if (this.ghost) this.swallowClick();
    this.end();
    if (ids.some((id, i) => id !== before[i])) this.save(ids);
  }

  /** Das Loslassen soll das Fahrzeug nicht noch auf- oder zuklappen. */
  swallowClick() {
    const swallow = e => { e.stopPropagation(); e.preventDefault(); };
    window.addEventListener('click', swallow, true);
    setTimeout(() => window.removeEventListener('click', swallow, true), 50);
  }

  end() {
    clearTimeout(this.timer);
    this.listening.abort();
    this.ghost?.remove();
    this.box.classList.remove('sorting');
    this.items().forEach(x => x.classList.remove('lifted', 'before', 'after'));
    this.item = this.ghost = null;
  }
}
