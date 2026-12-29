// Garage – Einträge einer Liste durch Ziehen umordnen, mit der Maus wie mit dem Finger: Fahrzeuge in der Seitenleiste
// und Zeilen im Steckbrief. Die Ziehfunktion des Browsers taugt dafür nicht: Am Finger fehlt sie, und Firefox zieht Knöpfe
// nur am Schriftzeichen.
'use strict';

const STILL_PX = 8, INDENT_PX = 24;

/**
 * Macht die Einträge in [box] verschiebbar.
 * items: Auswahl der Einträge · handle: woran man sie zieht · hold: so lange (ms) muss der Finger vorher still liegen,
 * solange gehört die Bewegung dem Scrollen · picture: was als Abbild am Zeiger hängt (sonst der ganze Eintrag) ·
 * span: wie viele Einträge ab dem gezogenen mitwandern · moved(von, vor): neuer Platz vor dem bisherigen Eintrag „vor“,
 * die Anzahl der Einträge steht für das Ende.
 */
class DragSort {
  constructor(box, { items, handle, moved, hold = 0, picture = x => x, span = () => 1 }) {
    Object.assign(this, { box, handle, moved, hold, picture, span, items: () => [...box.querySelectorAll(items)] });
    box.addEventListener('pointerdown', e => this.press(e));
    // Solange gezogen wird, soll der Browser weder scrollen noch sein eigenes Menü zeigen oder ein Bild ziehen
    box.addEventListener('touchmove', e => { if (this.ghost) e.preventDefault(); }, { passive: false });
    box.addEventListener('contextmenu', e => { if (this.ghost) e.preventDefault(); });
    box.addEventListener('dragstart', e => { if (e.target.closest(handle)) e.preventDefault(); });
  }

  press(e) {
    const handle = e.target.closest(this.handle), from = this.items().findIndex(x => x.contains(handle));
    if (!handle || from < 0 || e.button || this.listening) return;
    Object.assign(this, { from, to: from, start: e, listening: new AbortController() });
    const wait = this.hold && e.pointerType !== 'mouse';
    if (wait) this.timer = setTimeout(() => this.lift(), this.hold);
    const on = (type, f) => window.addEventListener(type, f, { signal: this.listening.signal, capture: true });
    const same = f => m => { if (m.pointerId === e.pointerId) f(m); };
    on('pointermove', same(m => {
      const far = Math.hypot(m.clientX - e.clientX, m.clientY - e.clientY) > STILL_PX;
      if (far && !this.ghost) wait ? this.end() : this.lift();
      if (this.ghost) this.move(m);
    }));
    on('pointerup', same(() => this.drop()));
    on('pointercancel', same(() => this.end()));
    on('keydown', k => { if (k.key === 'Escape' && this.ghost) { k.stopPropagation(); this.end(); } });
  }

  /** Ein Abbild folgt dem Zeiger nach oben und unten, die Einträge selbst bleiben blass an ihrem Platz stehen. */
  lift() {
    const items = this.items(), shown = this.picture(items[this.from]), at = shown.getBoundingClientRect();
    this.ghost = shown.cloneNode(true);
    const typed = shown.querySelectorAll('input');
    this.ghost.querySelectorAll('input').forEach((x, i) => { x.value = typed[i].value; });
    this.ghost.classList.add('ghost');
    this.ghost.setAttribute('aria-hidden', 'true');
    // Etwas eingerückt, damit die Linie an der neuen Stelle links daneben zu sehen bleibt
    Object.assign(this.ghost.style, { left: at.left + INDENT_PX + 'px', top: at.top + 'px', width: at.width - INDENT_PX + 'px', margin: 0 });
    this.box.after(this.ghost);
    this.until = this.from + this.span(this.from);
    items.slice(this.from, this.until).forEach(x => x.classList.add('lifted'));
    this.box.classList.add('sorting');
    navigator.vibrate?.(15);
  }

  /** Neuer Platz: vor dem ersten Eintrag, dessen Mitte unter dem Zeiger liegt, sonst am Ende. */
  move(m) {
    this.ghost.style.transform = `translateY(${m.clientY - this.start.clientY}px)`;
    const items = this.items();
    const below = items.findIndex(x => { const r = x.getBoundingClientRect(); return m.clientY < r.top + r.height / 2; });
    const to = below < 0 ? items.length : below;
    if (to === this.to) return;
    this.to = to;
    items.forEach((x, i) => {
      x.classList.toggle('drop-before', this.changes && i === to);
      x.classList.toggle('drop-after', this.changes && to === items.length && i === to - 1);
    });
    this.picture(items[Math.min(to, items.length - 1)]).scrollIntoView({ block: 'nearest' });
  }

  /** Innerhalb dessen, was gerade wandert, ändert sich nichts. */
  get changes() { return this.to < this.from || this.to > this.until; }

  drop() {
    const { ghost, from, to } = this, changes = ghost && this.changes;
    if (ghost) this.swallowClick();
    this.end();
    if (changes) this.moved(from, to);
  }

  /** Das Loslassen soll den Eintrag nicht noch anklicken. */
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
    this.items().forEach(x => x.classList.remove('lifted', 'drop-before', 'drop-after'));
    this.listening = this.ghost = null;
  }
}
