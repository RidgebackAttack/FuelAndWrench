// Formular-Dialog: ein Gerüst für alle Eingaben, dazu das Verkleinern und Hochladen von Bildern.
// Nutzt die Hilfen aus base.js.
'use strict';

/** Neue Kennung wie in der App (UUID v4); getRandomValues geht auch ohne HTTPS. */
const uuid = () => { const b = crypto.getRandomValues(new Uint8Array(16)); b[6] = (b[6] & 15) | 64; b[8] = (b[8] & 63) | 128;
  const h = [...b].map(x => x.toString(16).padStart(2, '0')).join(''); return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`; };
const pad = n => String(n).padStart(2, '0');
const toLocal = (ms, withTime) => { const d = new Date(ms || Date.now()); const s = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`; return withTime ? `${s}T${pad(d.getHours())}:${pad(d.getMinutes())}` : s; };
const parseNum = s => { const t = String(s).trim().replace(/\s/g, ''); if (!t) return null; const n = Number(t.includes(',') ? t.replace(/\./g, '').replace(',', '.') : t); return isNaN(n) ? NaN : n; };
const plain = (x, digits) => x == null || x === 0 || isNaN(x) ? '' : nf(x, digits).replace(/\./g, '');

/**
 * Feld eines Formulars. type: text, password, area, int, dec, date, datetime, bool, select, combo (mit Vorschlägen), multi, set (Radsatz),
 * tread (Profiltiefe), files (Belege), custom (eigene Eingabe: mount(Feld, Dialog) liefert eine Funktion für den Wert), note (nur Hinweis, mit plain ohne Signalfarbe). Weitere Angaben: req (Pflicht), opts (Auswahl), wide (ganze Breite),
 * digits, empty (Wert eines leeren Zahlenfelds, sonst 0), hint, show(Werte) = nur dann sichtbar.
 * label und hint dürfen von den Werten abhängen.
 */
const field = (key, label, type = 'text', o = {}) => ({ key, label, type, ...o });
const optionList = (list, val, texts) => list.map(o => `<option value="${esc(o)}" ${o === val ? 'selected' : ''}>${esc(texts?.[o] ?? o) || '–'}</option>`).join('');

const TREAD_NAMES = { VL: 'Vorne links', VR: 'Vorne rechts', HL: 'Hinten links', HR: 'Hinten rechts', V: 'Vorne', H: 'Hinten' };
const treadKeys = v => v.vehicleType === 'Motorrad' ? ['V', 'H'] : ['VL', 'VR', 'HL', 'HR'];
/** Format der App: „VL:alt:neu;VR:alt:neu“. */
const parseTread = s => Object.fromEntries((s || '').split(';').map(p => p.split(':')).filter(p => p.length > 2 && p[0]).map(p => [p[0], [p[1], p[2]].map(x => x === '' ? null : Number(x))]));
const encodeTread = m => Object.entries(m).filter(([, x]) => x[0] != null || x[1] != null).map(([k, x]) => `${k}:${x[0] ?? ''}:${x[1] ?? ''}`).join(';');

function control(f, val, v) {
  const n = `name="${f.key}"`;
  switch (f.type) {
    case 'bool': return `<input type="checkbox" ${n} ${val ? 'checked' : ''}>`;
    case 'select': return `<select ${n}>${optionList([...new Set([...(f.req ? [] : ['']), ...f.opts, val ?? ''])].filter(o => o !== '' || !f.req), val ?? '', f.texts)}</select>`;
    case 'set': return `<select ${n}><option value="">–</option>${of(S.data.tireSets, v.id).map(t => `<option value="${esc(t.id)}" ${t.id === val ? 'selected' : ''}>${esc(S.summaries[v.id].tires.find(x => x.id === t.id)?.label || t.season)}</option>`).join('')}</select>`;
    case 'combo': return `<input ${n} value="${esc(val)}" list="dl-${f.key}" autocomplete="off"><datalist id="dl-${f.key}">${f.opts.map(o => `<option value="${esc(o)}">`).join('')}</datalist>`;
    case 'area': return `<textarea ${n} rows="2">${esc(val)}</textarea>`;
    case 'date': case 'datetime': return `<input type="${f.type === 'date' ? 'date' : 'datetime-local'}" ${n} value="${val ? toLocal(val, f.type === 'datetime') : ''}">`;
    case 'int': return `<input ${n} inputmode="numeric" value="${val || ''}">`;
    case 'dec': return `<input ${n} inputmode="decimal" value="${plain(val, f.digits ?? 2)}">`;
    case 'multi': return `<div class="chips">${f.opts.map(o => `<label class="chip"><input type="checkbox" data-multi="${f.key}" value="${esc(o)}" ${(val || '').split('|').includes(o) ? 'checked' : ''}>${esc(o)}</label>`).join('')}</div>`;
    case 'tread': return `<div class="tread-in">${treadKeys(v).map(k => `<fieldset><legend>${TREAD_NAMES[k]}</legend>${f.cols.map(([i, t]) =>
      `<label>${t ? `<span class="muted">${t}</span>` : ''}<span class="unit"><input data-tread="${k}" data-i="${i}" inputmode="decimal" aria-label="${TREAD_NAMES[k]} ${t}" value="${plain(val?.[k]?.[i], 1)}"><i>mm</i></span></label>`).join('')}</fieldset>`).join('')}</div>`;
    case 'files': return '<div class="uploads"></div>';
    case 'custom': return '<div class="custom"></div>';
    case 'password': return `<input ${n} type="password" autocomplete="${f.auto}">`;
    default: return `<input ${n} value="${esc(val)}">`;
  }
}

/** Feldarten über die ganze Breite, und solche aus mehreren Eingaben, die kein gemeinsames label haben können. */
const WIDE = ['bool', 'area', 'multi', 'tread', 'files', 'custom', 'note'], COMPOSED = ['multi', 'tread', 'files', 'custom'];

/** Eine nicht negative Zahl; null = leer, NaN = keine gültige Zahl. */
const readNumber = s => { const n = parseNum(s); return s.trim() && (isNaN(n) || n < 0) ? NaN : n; };

/**
 * Wert eines Feldes [f] aus dem Dialog [d], je Feldart; [s] = Rohwert, [fail] meldet einen Fehler am Feld. undefined lässt den
 * bisherigen Wert stehen. Fehlt die Art hier, gilt der Rohwert.
 */
const READERS = {
  note: () => undefined,
  files: () => undefined,   // werden erst beim Speichern hochgeladen
  custom: (f, d) => d.custom[f.key](),
  multi: (f, d) => d.all(`[data-multi="${f.key}"]:checked`).map(x => x.value).join('|'),
  tread(f, d, s, fail) {
    const values = { ...(d.rec[f.key] || {}) };
    for (const { value, dataset: { tread, i } } of d.all(`[data-field="${f.key}"] [data-tread]`)) {
      const n = readNumber(value);
      if (Number.isNaN(n) || n > 20) fail('Bitte Millimeter eintragen, z. B. 6,5');
      else (values[tread] = [...(values[tread] || [null, null])])[i] = n;
    }
    return values;
  },
  dec(f, d, s, fail) {
    const n = readNumber(s);
    if (Number.isNaN(n)) return fail('Keine gültige Zahl');
    if (f.req && !n) return fail('Größer als 0 bitte');
    return n ?? ('empty' in f ? f.empty : 0);
  },
  int(f, d, s, fail) { const n = READERS.dec(f, d, s, fail); return n && Math.round(n); },
  datetime(f, d, s, fail) {
    if (!s) return 0;
    // Unverändert: Uhrzeit des Eintrags behalten (Reihenfolge am selben Tag)
    const old = d.rec[f.key], day = f.type === 'date';
    if (old && s === toLocal(old, !day)) return undefined;
    const t = new Date(day ? s + 'T12:00' : s).getTime();
    return isNaN(t) ? fail('Kein gültiges Datum') : t;
  },
};
READERS.date = READERS.datetime;

/**
 * Dialog mit [fields] zu den Werten [rec]. [save] bekommt die eingelesenen Werte und liefert ein Promise; danach schließt sich
 * der Dialog und die Ansicht lädt neu. [remove] zeigt „Löschen“, [changed](form, Feldname) reagiert auf Eingaben.
 */
class FormDialog {
  constructor({ title, intro = '', fields, rec, v, save, submit = 'Speichern', remove = null, removeNote = '', changed = null, check = null, done = null, wide = false }) {
    Object.assign(this, { fields, rec, v, save, remove, removeNote, onChange: changed, check, done, touched: false });
    this.overlay = document.createElement('div');
    this.overlay.className = 'overlay';
    this.overlay.innerHTML = `<form class="dialog${wide ? ' broad' : ''}" novalidate><h2>${title}</h2>${intro ? `<p class="muted">${intro}</p>` : ''}
      <div class="grid">${fields.map(f => this.block(f)).join('')}</div>
      <p class="err" id="formErr" aria-live="polite"></p>
      <div class="foot">${remove ? '<button type="button" class="btn danger" id="del">Löschen</button>' : ''}
        <div class="right"><button type="button" class="btn" id="cancel">Abbrechen</button><button class="btn primary">${submit}</button></div></div></form>`;
    document.body.appendChild(this.overlay);
    this.form = this.overlay.querySelector('form');
    if (v) this.form.dataset.vehicle = v.id;
    this.files = Object.fromEntries(this.ofType('files').map(f => [f.key, (rec[f.key] || '').split('|').filter(Boolean)]));
    this.bind();
    this.ofType('files').forEach(f => this.showFiles(f));
    this.custom = Object.fromEntries(this.ofType('custom').map(f => [f.key, f.mount(this.box(f.key).querySelector('.custom'), this.context())]));
    this.refresh();
    this.all('input,select').find(x => x.type !== 'file' && x.type !== 'range')?.focus();
  }

  all(selector) { return [...this.form.querySelectorAll(selector)]; }
  ofType(type) { return this.fields.filter(f => f.type === type); }
  box(key) { return this.form.querySelector(`[data-field="${key}"]`); }
  errorOf(key) { return this.form.querySelector(`[data-err="${key}"]`); }
  fail(text) { this.form.querySelector('#formErr').textContent = text; }
  close() { this.overlay.remove(); }

  /** Was eine eigene Eingabe (Feldart custom) vom Dialog braucht. */
  context() {
    return {
      form: this.form, run: action => this.run(action), fail: text => this.fail(text), refresh: () => this.refresh(), changed: name => this.changed(name),
      attach: (key, file) => { this.files[key].push({ file, type: file.type }); this.showFiles(this.fields.find(f => f.key === key)); },
    };
  }

  /** Feld mit Beschriftung, Hinweis und Platz für einen Fehler. */
  block(f) {
    const head = `<span data-label="${f.key}">${typeof f.label === 'function' ? f.label({ ...this.rec }) : f.label}</span>`;
    const wrap = (kind, body) => `<div class="${WIDE.includes(f.type) || f.wide ? 'wide' : ''} ${kind}" data-field="${f.key}">${body}</div>`;
    if (f.type === 'note') return wrap(f.plain ? 'box' : 'note', head);
    const foot = (f.hint ? `<span class="hint" data-hint="${f.key}"></span>` : '') + `<span class="field-err" data-err="${f.key}"></span>`;
    const body = control(f, this.rec[f.key], this.v), tag = COMPOSED.includes(f.type) ? 'div' : 'label';
    return wrap('fld', f.type === 'bool' ? `<label class="check">${body} ${head}</label>${foot}` : `<${tag}>${head}${body}${foot}</${tag}>`);
  }

  /** Belege eines Feldes: schon hinterlegte als Name, neue als Datei, die erst beim Speichern hochgeladen wird. */
  showFiles(f) {
    const list = this.files[f.key], box = this.box(f.key).querySelector('.uploads');
    const image = x => typeof x === 'string' ? (S.attachments.includes(x) ? fileThumb(x) : 'fehlt')
      : x.type === 'application/pdf' ? 'PDF' : `<img src="${x.url ||= URL.createObjectURL(x.file)}" alt="">`;
    box.innerHTML = list.map((x, i) => `<span class="receipt">${image(x)}<button type="button" data-drop="${i}" title="Entfernen" aria-label="Beleg ${i + 1} entfernen">×</button></span>`).join('') +
      '<label class="receipt add" title="Foto oder PDF hinzufügen">+<input type="file" accept="image/*,application/pdf" multiple aria-label="Foto oder PDF hinzufügen"></label>';
    box.querySelectorAll('[data-drop]').forEach(b => b.addEventListener('click', () => { list.splice(+b.dataset.drop, 1); this.showFiles(f); }));
    box.querySelector('input').addEventListener('change', e => { list.push(...[...e.target.files].map(file => ({ file, type: file.type }))); this.showFiles(f); });
  }

  async uploadFiles() {
    for (const list of Object.values(this.files)) {
      for (let i = 0; i < list.length; i++) if (typeof list[i] !== 'string') list[i] = await uploadFile(list[i].file);
    }
    return Object.fromEntries(Object.entries(this.files).map(([key, list]) => [key, list.join('|')]));
  }

  /** Rohwerte für show/label/hint: Text, Häkchen als true/false. */
  raw() {
    const { elements } = this.form;
    return Object.fromEntries(this.fields.filter(f => elements[f.key]).map(({ key, type }) =>
      [key, type === 'bool' ? elements[key].checked : type === 'password' ? elements[key].value : elements[key].value.trim()]));
  }

  refresh() {
    const vals = this.raw();
    for (const f of this.fields) {
      if (f.show) this.box(f.key).hidden = !f.show(vals);
      if (typeof f.label === 'function') this.form.querySelector(`[data-label="${f.key}"]`).innerHTML = f.label(vals);
      if (f.hint) this.form.querySelector(`[data-hint="${f.key}"]`).textContent = (typeof f.hint === 'function' ? f.hint(vals, this.form) : f.hint) || '';
    }
  }

  changed(name) {
    this.onChange?.(this.form, name, this.raw(), () => this.refresh());
    this.refresh();
  }

  /** Eingelesene Werte oder null, wenn etwas fehlt oder nicht stimmt; die Meldungen stehen dann an den Feldern. */
  read() {
    const vals = this.raw(), out = { ...this.rec };
    let ok = true;
    const fail = (key, text) => { ok = false; this.errorOf(key).textContent = text; };
    for (const f of this.fields.filter(f => !f.show || f.show(vals))) {
      const s = vals[f.key];
      // Ein Häkchen darf leer bleiben, eigene und zusammengesetzte Eingaben prüfen selbst
      if (f.req && !s && f.type !== 'bool' && f.type !== 'note' && !COMPOSED.includes(f.type)) { fail(f.key, 'Bitte ausfüllen'); continue; }
      const x = READERS[f.type] ? READERS[f.type](f, this, s, text => fail(f.key, text)) : s;
      if (x !== undefined) out[f.key] = x;
    }
    if (ok) Object.entries(this.check?.(out) || {}).forEach(([key, text]) => fail(key, text));
    if (!ok) this.all('.field-err').find(x => x.textContent)?.scrollIntoView({ block: 'center' });
    return ok ? out : null;
  }

  /** [action] ausführen, danach schließen und neu laden; ein Fehler bleibt im Dialog stehen. */
  async run(action) {
    const buttons = this.all('.btn:not(:disabled)');
    buttons.forEach(b => { b.disabled = true; });
    try {
      const result = await action();
      this.close();
      await reload();
      this.done?.(result);
    } catch (err) {
      this.fail(err.message);
      buttons.forEach(b => { b.disabled = false; });
    }
  }

  /** Danebentippen oder Esc verwirft keine angefangenen Eingaben. */
  leave() {
    if (this.touched) this.fail('Noch nicht gespeichert – bitte „Speichern“ oder „Abbrechen“ wählen.'); else this.close();
  }

  bind() {
    const { form, overlay } = this;
    overlay.addEventListener('mousedown', e => { if (e.target === overlay) this.leave(); });
    overlay.addEventListener('keydown', e => { if (e.key === 'Escape') this.leave(); });
    form.querySelector('#cancel').addEventListener('click', () => this.close());
    form.querySelector('#del')?.addEventListener('click', ({ currentTarget: b }) => {
      if (b.dataset.sure) return this.run(this.remove);
      b.dataset.sure = '1';
      b.textContent = 'Wirklich löschen?';
      if (this.removeNote) this.fail(this.removeNote);
    });
    form.addEventListener('input', ({ target }) => {
      this.touched = true;
      const error = this.errorOf(target.name || target.closest('[data-field]')?.dataset.field);
      if (error) error.textContent = '';
      this.changed(target.name);
    });
    form.addEventListener('submit', e => {
      e.preventDefault();
      const out = this.read();
      if (out) this.run(async () => this.save({ ...out, ...await this.uploadFiles() }));
    });
  }
}

/** Beleg hochladen: PDFs unverändert, Fotos wie in der App auf höchstens 2000 Punkte verkleinert und als JPEG. */
async function uploadFile(file) {
  const body = file.type === 'application/pdf' ? file : await shrink(file, 2000);
  return (await api('/api/web/attachments', { method: 'POST', body, headers: BINARY })).name;
}
const BINARY = { 'Content-Type': 'application/octet-stream' };
/** Bild aufrecht (nach den Angaben der Kamera) öffnen. */
const openImage = file => createImageBitmap(file, { imageOrientation: 'from-image' }).catch(() => { throw new Error(`„${file.name}“ lässt sich nicht als Bild lesen.`); });
/** Ausschnitt [area] (Anteile, fehlt = ganzes Bild) als JPEG mit höchstens [side] Punkten Kantenlänge. */
function toJpeg(img, side, area = { x: 0, y: 0, w: 1, h: 1 }) {
  const w = img.width * area.w, h = img.height * area.h, k = Math.min(1, side / Math.max(w, h));
  const c = Object.assign(document.createElement('canvas'), { width: Math.max(1, Math.round(w * k)), height: Math.max(1, Math.round(h * k)) });
  c.getContext('2d').drawImage(img, img.width * area.x, img.height * area.y, w, h, 0, 0, c.width, c.height);
  return new Promise(r => c.toBlob(r, 'image/jpeg', .85));
}
const shrink = async (file, side) => toJpeg(await openImage(file), side);
