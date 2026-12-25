// Garage – Formulare: ein Gerüst für alle Eingaben und die Felder je Art, mit denselben Angaben wie in der App.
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

/**
 * Dialog mit [fields] zu den Werten [rec]. [save] bekommt die eingelesenen Werte und liefert ein Promise; danach schließt sich
 * der Dialog und die Ansicht lädt neu. [remove] zeigt „Löschen“, [changed](form, Feldname) reagiert auf Eingaben.
 */
function formDialog({ title, intro = '', fields, rec, v, save, submit = 'Speichern', remove = null, removeNote = '', changed = null, check = null, done = null, wide: big = false }) {
  const wide = f => f.wide || ['bool', 'area', 'multi', 'tread', 'files', 'custom', 'note'].includes(f.type);
  const text = (x, vals) => typeof x === 'function' ? x(vals) : x;
  const first = { ...rec };
  const block = f => {
    const head = `<span data-label="${f.key}">${text(f.label, first)}</span>`;
    const foot = (f.hint ? `<span class="hint" data-hint="${f.key}"></span>` : '') + `<span class="field-err" data-err="${f.key}"></span>`;
    const tag = ['multi', 'tread', 'files', 'custom'].includes(f.type) ? 'div' : 'label';
    const body = f.type === 'note' ? '' : control(f, rec[f.key], v);
    return `<div class="${wide(f) ? 'wide' : ''} ${f.type === 'note' ? (f.plain ? 'box' : 'note') : 'fld'}" data-field="${f.key}">` +
      (f.type === 'bool' ? `<label class="check">${body} ${head}</label>${foot}` : f.type === 'note' ? head : `<${tag}>${head}${body}${foot}</${tag}>`) + '</div>';
  };
  const ov = document.createElement('div');
  ov.className = 'overlay';
  ov.innerHTML = `<form class="dialog${big ? ' broad' : ''}" novalidate><h2>${title}</h2>${intro ? `<p class="muted">${intro}</p>` : ''}
      <div class="grid">${fields.map(block).join('')}</div>
      <p class="err" id="formErr" aria-live="polite"></p>
      <div class="foot">${remove ? '<button type="button" class="btn danger" id="del">Löschen</button>' : ''}
        <div class="right"><button type="button" class="btn" id="cancel">Abbrechen</button><button class="btn primary">${submit}</button></div></div></form>`;
  document.body.appendChild(ov);
  const form = ov.querySelector('form');
  if (v) form.dataset.vehicle = v.id;
  const el = k => form.elements[k];
  const errAt = k => form.querySelector(`[data-err="${k}"]`);
  const fail = t => { form.querySelector('#formErr').textContent = t; };
  const close = () => ov.remove();

  const files = Object.fromEntries(fields.filter(f => f.type === 'files').map(f => [f.key, (rec[f.key] || '').split('|').filter(Boolean)]));
  const showFiles = f => {
    const box = form.querySelector(`[data-field="${f.key}"] .uploads`);
    box.innerHTML = files[f.key].map((x, i) => `<span class="receipt">${typeof x !== 'string' ? (x.type === 'application/pdf' ? 'PDF' : `<img src="${x.url ||= URL.createObjectURL(x.file)}" alt="">`)
      : S.attachments.includes(x) ? fileThumb(x) : 'fehlt'}<button type="button" data-drop="${i}" title="Entfernen" aria-label="Beleg ${i + 1} entfernen">×</button></span>`).join('') +
      '<label class="receipt add" title="Foto oder PDF hinzufügen">+<input type="file" accept="image/*,application/pdf" multiple aria-label="Foto oder PDF hinzufügen"></label>';
    bindThumbs();
    box.querySelectorAll('[data-drop]').forEach(b => b.addEventListener('click', () => { files[f.key].splice(+b.dataset.drop, 1); showFiles(f); }));
    box.querySelector('input').addEventListener('change', e => { files[f.key].push(...[...e.target.files].map(file => ({ file, type: file.type }))); showFiles(f); });
  };

  /** Rohwerte für show/label/hint: Text, Häkchen als true/false. */
  const raw = () => Object.fromEntries(fields.filter(f => el(f.key)).map(f => [f.key, f.type === 'bool' ? el(f.key).checked : f.type === 'password' ? el(f.key).value : el(f.key).value.trim()]));
  const refresh = () => {
    const vals = raw();
    for (const f of fields) {
      if (f.show) form.querySelector(`[data-field="${f.key}"]`).hidden = !f.show(vals);
      if (typeof f.label === 'function') form.querySelector(`[data-label="${f.key}"]`).innerHTML = f.label(vals);
      if (f.hint) form.querySelector(`[data-hint="${f.key}"]`).textContent = (typeof f.hint === 'function' ? f.hint(vals, form) : f.hint) || '';
    }
  };

  function read() {
    const vals = raw(), out = { ...rec };
    let ok = true;
    for (const f of fields) {
      if (f.show && !f.show(vals)) continue;
      const err = t => { ok = false; errAt(f.key).textContent = t; };
      const number = s => { const n = parseNum(s); return s.trim() && (isNaN(n) || n < 0) ? NaN : n; };
      if (f.type === 'note' || f.type === 'files') continue;
      if (f.type === 'custom') { const x = custom[f.key](); if (x !== undefined) out[f.key] = x; continue; }
      if (f.type === 'multi') { out[f.key] = [...form.querySelectorAll(`[data-multi="${f.key}"]:checked`)].map(x => x.value).join('|'); continue; }
      if (f.type === 'tread') {
        const m = { ...(rec[f.key] || {}) };
        form.querySelectorAll(`[data-field="${f.key}"] [data-tread]`).forEach(x => {
          const n = number(x.value);
          if (Number.isNaN(n) || n > 20) return err('Bitte Millimeter eintragen, z. B. 6,5');
          (m[x.dataset.tread] = [...(m[x.dataset.tread] || [null, null])])[x.dataset.i] = n;
        });
        out[f.key] = m;
        continue;
      }
      const s = vals[f.key];
      if (f.type === 'bool') { out[f.key] = s; continue; }
      if (f.req && !s) { err('Bitte ausfüllen'); continue; }
      if (f.type === 'int' || f.type === 'dec') {
        const n = number(s);
        if (Number.isNaN(n)) { err('Keine gültige Zahl'); continue; }
        if (f.req && !n) { err('Größer als 0 bitte'); continue; }
        out[f.key] = n == null ? ('empty' in f ? f.empty : 0) : f.type === 'int' ? Math.round(n) : n;
      } else if (f.type === 'date' || f.type === 'datetime') {
        // Unverändert: Uhrzeit des Eintrags behalten (Reihenfolge am selben Tag)
        if (s && rec[f.key] && s === toLocal(rec[f.key], f.type === 'datetime')) continue;
        const t = new Date(f.type === 'date' ? s + 'T12:00' : s).getTime();
        if (!s) out[f.key] = 0; else if (isNaN(t)) err('Kein gültiges Datum'); else out[f.key] = t;
      } else out[f.key] = s;
    }
    if (ok) for (const [k, t] of Object.entries(check?.(out) || {})) { ok = false; errAt(k).textContent = t; }
    if (!ok) [...form.querySelectorAll('.field-err')].find(x => x.textContent)?.scrollIntoView({ block: 'center' });
    return ok ? out : null;
  }

  const run = async action => {
    const buttons = form.querySelectorAll('.foot .btn');
    buttons.forEach(b => { b.disabled = true; });
    try { const r = await action(); close(); await reload(); done?.(r); }
    catch (err) { fail(err.message); buttons.forEach(b => { b.disabled = false; }); }
  };
  // Danebentippen oder Esc verwirft keine angefangenen Eingaben
  let touched = false;
  const leave = () => touched ? fail('Noch nicht gespeichert – bitte „Speichern“ oder „Abbrechen“ wählen.') : close();
  ov.addEventListener('mousedown', e => { if (e.target === ov) leave(); });
  form.querySelector('#cancel').addEventListener('click', close);
  ov.addEventListener('keydown', e => { if (e.key === 'Escape') leave(); });
  form.querySelector('#del')?.addEventListener('click', e => {
    if (e.currentTarget.dataset.sure) return run(remove);
    e.currentTarget.dataset.sure = '1';
    e.currentTarget.textContent = 'Wirklich löschen?';
    if (removeNote) fail(removeNote);
  });
  form.addEventListener('input', e => {
    touched = true;
    const k = e.target.name || e.target.closest('[data-field]')?.dataset.field;
    if (errAt(k)) errAt(k).textContent = '';
    changed?.(form, e.target.name, raw(), refresh);
    refresh();
  });
  form.addEventListener('submit', e => {
    e.preventDefault();
    const out = read();
    if (out) run(async () => {
      for (const [k, list] of Object.entries(files)) {
        for (let i = 0; i < list.length; i++) if (typeof list[i] !== 'string') list[i] = await uploadFile(list[i].file);
        out[k] = list.join('|');
      }
      return save(out);
    });
  });
  fields.filter(f => f.type === 'files').forEach(showFiles);
  const custom = Object.fromEntries(fields.filter(f => f.type === 'custom').map(f => [f.key, f.mount(form.querySelector(`[data-field="${f.key}"] .custom`),
    { form, run, fail, refresh, attach: (key, file) => { files[key].push({ file, type: file.type }); showFiles(fields.find(x => x.key === key)); }, changed: name => { changed?.(form, name, raw(), refresh); refresh(); } })]));
  refresh();
  [...form.querySelectorAll('input,select')].find(x => x.type !== 'file' && x.type !== 'range')?.focus();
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

// ---------------- Einträge ----------------
const ELECTRIC = 'Strom';
const odoOf = v => S.summaries[v.id]?.odometer || 0;
const newest = list => [...list].sort((a, b) => b.timestamp - a.timestamp)[0];
const mountedOf = v => S.summaries[v.id].tires.find(t => t.mounted);
const isOilChange = s => s.oilChange || (s.category !== 'Öl' && /öl\s*-?\s*wechsel|oil\s*change|olieskift/i.test(s.title || ''));
const CURRENCY = { '€': 'EUR', '£': 'GBP', '$': 'USD' };
const currencyCode = v => CURRENCY[v.currency] || v.currency || 'EUR';
const perUnit = v => v.consumptionFormat === 'perUnit';

/**
 * Je Art: list = Liste im Bestand, view = Ansicht, fields(v, Eintrag, neu), fresh(v) = Vorgaben, load/store = Umrechnung zwischen
 * Eintrag und Formular, check = Prüfung (Feld → Meldung), changed = Reaktion auf Eingaben.
 */
const FORMS = {
  refuel: {
    list: 'refuels', view: 'betankungen', title: 'Betankung',
    fields: (v, isNew) => {
      const charge = x => x.fuelType === ELECTRIC, unit = x => amountUnit(v, x.fuelType), cur = x => esc(x.payCurrency || v.currency || '€');
      const own = S.data.refuels.map(r => r.stationBrand).filter(Boolean), used = [...new Set(own)].sort((a, b) => own.filter(x => x === b).length - own.filter(x => x === a).length);
      return [
        ...(isNew && S.ocr ? [receiptField(v)] : []),
        field('timestamp', 'Datum', 'datetime', { req: true }), field('odometer', `Kilometerstand (${dist(v)})`, 'int', { req: true }),
        field('fuelType', 'Kraftstoff', 'select', { req: true, opts: [...S.summaries[v.id].fuels, ...(v.driveType === 'Plug-in-Hybrid' ? [ELECTRIC] : [])] }),
        field('amount', x => `${charge(x) ? 'Energie' : 'Menge'} (${unit(x)})`, 'dec', { req: true }),
        field('ppu', x => `Preis je ${unit(x)} (${cur(x)})`, 'dec', { digits: 3 }), field('totalPrice', x => `Betrag (${cur(x)})`, 'dec', { req: true }),
        field('payCurrency', 'Bezahlt in', 'select', { opts: S.options.currencies.filter(c => c !== currencyCode(v)), texts: { '': currencyCode(v) } }),
        field('fxRate', x => `Kurs: ${cur(x)} je 1 ${esc(v.currency || '€')}`, 'dec', { digits: 4, empty: null, show: x => !!x.payCurrency,
          
          hint: (x, form) => { const t = parseNum(x.totalPrice), r = parseNum(x.fxRate); return [t && r && `= ${nf(t / r, 2)} ${v.currency || '€'}`, form?.dataset.rateInfo].filter(Boolean).join(' · '); } }),
        field('fullTank', x => charge(x) ? 'Bis zum Ladeziel geladen' : 'Vollgetankt', 'bool'),
        field('missedPrevious', x => charge(x) ? 'Vorheriges Laden nicht erfasst' : 'Vorherige Betankung nicht erfasst', 'bool'),
        field('chargeLocation', 'Ladeort', 'select', { opts: S.options.chargeLocations, show: charge }),
        field('socStart', 'Akku vorher (%)', 'int', { empty: null, show: charge }), field('socEnd', 'Akku nachher (%)', 'int', { empty: null, show: charge }),
        field('obcConsumption', x => `Verbrauch laut Bordcomputer (${perUnit(v) ? `${dist(v)}/${unit(x)}` : `${unit(x)}/100 ${dist(v)}`})`, 'dec', { digits: 1, empty: null }),
        field('stationBrand', x => charge(x) ? 'Anbieter' : 'Tankstelle', 'combo', { opts: [...new Set([...used, ...S.options.brands, ...(v.driveType === 'Verbrenner' ? [] : S.options.chargeNetworks)])] }),
        field('stationAddress', 'Adresse', 'text', { wide: true }),
        field('drivingStyle', 'Fahrweise', 'select', { opts: S.options.drivingStyles }), field('routeType', 'Strecke', 'select', { opts: S.options.routeTypes }),
        field('tireType', 'Reifen', 'select', { opts: S.options.tireTypes }), field('extras', 'Extras', 'multi', { opts: S.options.extras }),
        field('note', 'Notiz', 'area'), field('attachments', 'Belege', 'files'),
      ];
    },
    fresh: v => {
      const last = newest(of(S.data.refuels, v.id)), sets = of(S.data.tireSets, v.id);
      const set = sets.find(t => t.id === mountedOf(v)?.id) || (sets.length === 1 ? sets[0] : null);
      return { timestamp: Date.now(), odometer: odoOf(v), fullTank: true, fuelType: last?.fuelType || v.defaultFuelType, stationBrand: last?.stationBrand || '',
        drivingStyle: last?.drivingStyle || 'Normal', routeType: last?.routeType || 'Gemischt', tireType: set?.season || last?.tireType || '' };
    },
    load: (r, v) => {
      const total = r.payCurrency && r.payTotal != null ? r.payTotal : r.totalPrice;
      return { ...r, totalPrice: total, ppu: r.amount ? total / r.amount : null, obcConsumption: perUnit(v) && r.obcConsumption ? 100 / r.obcConsumption : r.obcConsumption };
    },
    store: ({ ppu, ...r }, v) => {
      const foreign = !!r.payCurrency, charge = r.fuelType === ELECTRIC, pct = x => x == null ? null : Math.min(100, x);
      return { ...r, totalPrice: foreign ? r.totalPrice / r.fxRate : r.totalPrice, payTotal: foreign ? r.totalPrice : null, fxRate: foreign ? r.fxRate : null,
        obcConsumption: r.obcConsumption ? (perUnit(v) ? 100 / r.obcConsumption : r.obcConsumption) : null,
        chargeLocation: charge ? r.chargeLocation || '' : '', socStart: charge ? pct(r.socStart) : null, socEnd: charge ? pct(r.socEnd) : null };
    },
    check: r => r.payCurrency && !r.fxRate ? { fxRate: 'Bitte den Kurs eintragen' } : {},
    changed: (form, name, x, refresh) => {
      if (name === 'fxRate') Object.assign(form.dataset, { rate: 'hand', rateInfo: '' });
      if (name === 'payCurrency' && form.dataset.rate === 'hand') form.dataset.rate = '';
      if (name === 'payCurrency' || name === 'timestamp') loadRate(form, vehicle(form.dataset.vehicle), refresh);
      const a = parseNum(x.amount), p = parseNum(x.ppu), t = parseNum(x.totalPrice);
      if (name === 'totalPrice' && a && t) form.elements.ppu.value = plain(t / a, 3);
      if ((name === 'ppu' || name === 'amount') && a && p) form.elements.totalPrice.value = plain(a * p, 2);
    },
  },

  service: {
    list: 'services', view: 'service', title: 'Service-Eintrag',
    fields: v => {
      const cat = c => x => x.category === c, tires = cat('Reifen'), sets = of(S.data.tireSets, v.id).length > 0;
      const oil = x => !['Öl', 'Reifen', 'HU/AU'].includes(x.category), oilUnit = v.volumeUnit?.startsWith('gal') ? 'gal' : 'l';
      return [
        field('timestamp', 'Datum', 'date', { req: true }), field('odometer', `Kilometerstand (${dist(v)})`, 'int'),
        field('category', 'Kategorie', 'select', { req: true, opts: S.options.serviceCategories }), field('title', 'Arbeit', 'combo', { req: true, opts: S.options.serviceTitles }),
        field('huResult', 'Ergebnis', 'select', { opts: S.options.huResults, wide: true, show: cat('HU/AU'),
          hint: x => x.huResult === 'erhebliche Mängel' ? 'Keine neue Plakette – die Erinnerung bleibt, bis die Nachprüfung als bestanden eingetragen ist.'
            : 'Beim Speichern wird die nächste HU eingetragen, außer es gibt schon eine neuere.' }),
        field('oilChange', 'Ist ein Ölwechsel', 'bool', { show: oil }),
        field('oilAmount', `Ölmenge (${oilUnit})`, 'dec', { empty: null, show: x => x.category === 'Öl' || (oil(x) && x.oilChange) }),
        field('removedTireSetId', 'Abmontiert und eingelagert', 'set', { show: x => sets && tires(x) }), field('tireSetId', 'Montiert', 'set', { show: x => sets && tires(x) }),
        field('tireSeason', 'Reifenart', 'select', { opts: S.options.tireTypes, show: x => !sets && tires(x) }), field('tireBrand', 'Hersteller', 'combo', { opts: S.options.tireBrands, show: x => !sets && tires(x) }),
        field('tireModel', 'Reifenname', 'text', { show: x => !sets && tires(x) }), field('tireSize', 'Größe', 'text', { show: x => !sets && tires(x) }),
        field('treadDepth', 'Profiltiefe <span class="muted">(leere Felder sind erlaubt)</span>', 'tread', { cols: sets ? [[0, 'eingelagert'], [1, 'montiert']] : [[0, 'alt'], [1, 'neu']], show: tires }),
        field('cost', `Kosten (${esc(v.currency || '€')})`, 'dec'), field('workshop', 'Werkstatt'),
        field('note', 'Notiz', 'area'), field('attachments', x => x.category === 'HU/AU' ? 'Prüfbericht' : 'Belege', 'files'),
      ];
    },
    fresh: v => ({ category: 'Wartung', timestamp: Date.now(), odometer: odoOf(v), ...wheelChange(v) }),
    load: (s, v, isNew) => ({ ...s, treadDepth: parseTread(s.treadDepth), oilChange: isOilChange(s), huResult: s.huResult || (isNew ? 'bestanden' : '') }),
    store: s => {
      const tires = s.category === 'Reifen', oil = s.category === 'Öl', change = !oil && !tires && s.category !== 'HU/AU' && s.oilChange;
      return { ...s, treadDepth: tires ? encodeTread(s.treadDepth) : '', huResult: s.category === 'HU/AU' ? s.huResult : '', oilChange: change, oilAmount: oil || change ? s.oilAmount : null,
        ...(tires ? {} : { tireSetId: '', removedTireSetId: '', tireSeason: '', tireBrand: '', tireModel: '', tireSize: '' }) };
    },
    check: s => s.category === 'Reifen' && s.tireSetId && s.tireSetId === s.removedTireSetId ? { tireSetId: 'Derselbe Satz kann nicht zugleich abmontiert sein' } : {},
    changed: (form, name, x) => {
      const title = { 'HU/AU': 'HU/TÜV', 'Öl': 'Öl nachgefüllt', Reifen: 'Radwechsel' };
      if (name === 'category' && (!x.title || Object.values(title).includes(x.title))) form.elements.title.value = title[x.category] || '';
    },
    done: r => r?.message !== 'Gespeichert.' && toast(r?.message),
  },

  expense: {
    list: 'expenses', view: 'kosten', title: 'Kosten',
    fields: v => [
      field('timestamp', 'Datum', 'date', { req: true }), field('category', 'Kategorie', 'select', { req: true, opts: S.options.expenseCategories }),
      field('title', 'Bezeichnung'), field('amount', `Betrag (${esc(v.currency || '€')})`, 'dec', { req: true }), field('note', 'Notiz', 'area'), field('attachments', 'Belege', 'files'),
    ],
    fresh: () => ({ category: 'Versicherung', timestamp: Date.now() }),
  },

  trip: {
    list: 'trips', view: 'fahrtenbuch', title: 'Fahrt',
    fields: (v, isNew, id) => [
      field('startTime', 'Beginn', 'datetime', { req: true }), field('endTime', 'Ende', 'datetime', { req: true }),
      field('startKm', `${dist(v)} am Beginn`, 'int', { req: true }), field('endKm', `${dist(v)} am Ende`, 'int', { req: true }),
      field('startPlace', 'Von'), field('endPlace', 'Nach'), field('driver', 'Fahrer', 'text', { wide: true }),
      ...(!isNew && previousTrip(v, id) ? [mergeField(v, id)] : []),
    ],
    fresh: v => { const t = Date.now(); return { startTime: t - 3600000, endTime: t, startKm: odoOf(v), endKm: odoOf(v) }; },
    // Von Hand geänderte Kilometer sind nicht mehr geschätzt
    store: t => { const old = S.data.trips.find(x => x.id === t.id); return { ...t, estimated: !!old?.estimated && old.startKm === t.startKm && old.endKm === t.endKm }; },
    check: t => ({ ...(t.endKm < t.startKm ? { endKm: 'Kleiner als am Beginn' } : {}), ...(t.endTime < t.startTime ? { endTime: 'Vor dem Beginn' } : {}) }),
  },

  reminder: {
    list: 'reminders', title: 'Erinnerung',
    fields: v => {
      const by = x => x.mode === 'Intervall', at = x => !by(x);
      const due = x => {
        const km = parseNum(x.intervalKm), m = parseNum(x.intervalMonths), from = x.lastDoneDate && new Date(x.lastDoneDate + 'T12:00');
        const parts = [km ? `${nf(km + (parseNum(x.lastDoneKm) || 0))} ${dist(v)}` : '', m && from ? date(from.setMonth(from.getMonth() + m)) : ''].filter(Boolean);
        return parts.length ? 'Nächste Fälligkeit: ' + parts.join(' oder ') : 'Nach Strecke, Zeit oder beidem – was zuerst eintritt. Nicht Benötigtes leer lassen.';
      };
      return [
        field('mode', 'Art', 'select', { req: true, opts: ['Intervall', 'Ablaufdatum'] }), field('title', 'Bezeichnung', 'combo', { req: true, opts: [...S.options.reminderTitles, ...S.options.expiryTitles] }),
        field('expiresAt', 'Läuft ab am', 'date', { show: at, hint: 'Sie werden 30 Tage vorher erinnert.' }),
        field('intervalKm', `Alle … ${dist(v)}`, 'int', { show: by }), field('intervalMonths', 'Alle … Monate', 'int', { show: by }),
        field('lastDoneKm', `Zuletzt erledigt bei (${dist(v)})`, 'int', { show: by }), field('lastDoneDate', 'Zuletzt erledigt am', 'date', { show: by }),
        field('warnBeforeKm', `Vorwarnung (${dist(v)} vorher)`, 'int', { show: by, hint: due, wide: true }),
      ];
    },
    fresh: v => ({ lastDoneKm: odoOf(v), lastDoneDate: Date.now(), warnBeforeKm: 500, intervalKm: 15000 }),
    load: r => ({ ...r, mode: r.expiresAt > 0 ? 'Ablaufdatum' : 'Intervall' }),
    store: ({ mode, ...r }) => mode === 'Intervall' ? { ...r, expiresAt: 0 } : { ...r, intervalKm: 0, intervalMonths: 0, warnBeforeKm: 0, lastDoneDate: Date.now() },
    check: r => r.mode === 'Ablaufdatum' ? (r.expiresAt ? {} : { expiresAt: 'Bitte ein Datum wählen' }) : r.intervalKm || r.intervalMonths ? {} : { intervalKm: 'Strecke oder Monate eintragen' },
    changed: (form, name, x) => {
      if (name === 'title' && x.title === 'HU/TÜV' && !x.intervalMonths) { form.elements.intervalKm.value = ''; form.elements.warnBeforeKm.value = ''; form.elements.intervalMonths.value = '24'; }
      if (name === 'title' && S.options.expiryTitles.includes(x.title)) form.elements.mode.value = 'Ablaufdatum';
    },
  },

  tireSet: {
    list: 'tireSets', view: 'reifen', title: 'Radsatz', removeNote: 'Bisherige Radwechsel-Einträge bleiben erhalten.',
    fields: v => {
      const moto = v.vehicleType === 'Motorrad', axle = (key, name, show) => {
        const at = x => x.differs ? ` ${name}` : '';
        return [
          field('brand' + key, x => 'Hersteller' + at(x), 'combo', { opts: S.options.tireBrands, show }), field('model' + key, x => 'Reifenname' + at(x), 'text', { show }),
          field('size' + key, x => 'Größe' + at(x), 'text', { show, wide: true, hint: 'z. B. 245/40 R19 98Y' }),
        ];
      };
      return [
        field('season', 'Reifenart', 'select', { opts: S.options.tireTypes, req: true, wide: true }), field('differs', 'Vorne und hinten verschiedene Reifen', 'bool'),
        ...axle('Front', 'vorne'), ...axle('Rear', 'hinten', x => x.differs),
        field('dotFront', moto ? 'DOT Vorderrad' : 'DOT Vorderachse', 'text', { hint: x => dotText(x.dotFront) }), field('dotRear', moto ? 'DOT Hinterrad' : 'DOT Hinterachse', 'text', { hint: x => dotText(x.dotRear) }),
        field('note', 'Notiz <span class="muted">(Felgen, Lagerort …)</span>', 'area'),
      ];
    },
    fresh: v => ({ season: 'Sommerreifen', differs: v.vehicleType === 'Motorrad' }),
    load: (t, v, isNew) => isNew ? t : { ...t, differs: ['brand', 'model', 'size'].some(k => (t[k + 'Front'] || '') !== (t[k + 'Rear'] || '')) },
    store: ({ differs, ...t }) => ({ ...t, ...(differs ? {} : { brandRear: t.brandFront, modelRear: t.modelFront, sizeRear: t.sizeFront }), dotFront: digits(t.dotFront), dotRear: digits(t.dotRear) }),
    check: t => Object.fromEntries(['dotFront', 'dotRear'].filter(k => t[k] && dotAge(t[k]) == null).map(k => [k, 'Kein gültiges Datum: Woche 01–53 und Jahr, z. B. 2321'])),
  },
};

/** Zeitlich vorige Fahrt desselben Fahrzeugs. */
function previousTrip(v, id) {
  const t = S.data.trips.find(x => x.id === id);
  return of(S.data.trips, v.id).filter(x => x.id !== id && x.startTime < t.startTime).sort((a, b) => b.startTime - a.startTime)[0];
}
/** Mit der vorigen Fahrt vereinen; die Strecken werden aneinandergesetzt, die Lücke zählt als Pause. */
const mergeField = (v, id) => field('merge', '', 'custom', { mount: (box, ctx) => {
  const t = S.data.trips.find(x => x.id === id), p = previousTrip(v, id), gap = Math.max(0, Math.round((t.startTime - p.endTime) / 60000));
  const pause = gap < 60 ? `${gap} Minuten` : gap < 2880 ? `${nf(gap / 60, 1)} Stunden` : `${nf(gap / 1440)} Tage`;
  box.innerHTML = `<div class="box"><b>Vorige Fahrt</b> ${dateTime(p.startTime)}: ${esc(p.startPlace || '–')} → ${esc(p.endPlace || '–')} <span class="muted">· ${pause} davor</span>
    <div class="actions"><button type="button" class="btn">Mit dieser Fahrt vereinen</button></div></div>`;
  const b = box.querySelector('.btn');
  b.addEventListener('click', () => { if (b.dataset.sure) return ctx.run(() => post('/api/web/trips/merge', { id })); b.dataset.sure = '1'; b.textContent = 'Wirklich vereinen? Aus beiden wird eine.'; });
  return () => undefined;
} });

const digits = s => (s || '').replace(/\D/g, '');
/** Alter in Jahren aus „WWJJ“ oder null. */
function dotAge(s) {
  const d = digits(s), week = +d.slice(0, 2);
  if (d.length !== 4 || week < 1 || week > 53) return null;
  const years = (Date.now() - new Date(2000 + +d.slice(2), 0, 1 + (week - 1) * 7)) / (365.25 * DAY);
  return years >= 0 ? years : null;
}
const dotText = s => dotAge(s) == null ? 'Letzte 4 Ziffern auf der Flanke, z. B. 2321 = Woche 23/2021' : `Woche ${digits(s).slice(0, 2)}/20${digits(s).slice(2)} · ${nf(dotAge(s), 1)} Jahre alt`;

/** Vorschlag für den nächsten Radwechsel: der montierte Satz kommt runter, ein anderer drauf – möglichst der zur Jahreszeit. */
function wheelChange(v) {
  const on = mountedOf(v), others = of(S.data.tireSets, v.id).filter(t => t.id !== on?.id);
  return { removedTireSetId: on?.id || '', tireSetId: (others.find(t => t.season === S.season) || others[0])?.id || '' };
}

/** [preset]: Vorgaben für einen neuen Eintrag samt vehicleId; [done] läuft nach dem Speichern; [heading] statt der üblichen Überschrift. */
function openForm(kind, id, preset = {}, done = null, heading = '') {
  const f = FORMS[kind];
  const v = vehicle(preset.vehicleId || route.v);
  const rec = id ? S.data[f.list].find(x => x.id === id) : { id: uuid(), vehicleId: v.id, ...f.fresh(v), ...preset };
  const send = r => post('/api/web/save', { [f.list]: [r] });
  formDialog({
    title: heading || `${f.title} ${id ? 'bearbeiten' : 'anlegen'}`, v, rec: f.load ? f.load(rec, v, !id) : rec, fields: f.fields(v, !id, id), check: f.check, changed: f.changed,
    save: out => send(f.store ? f.store(out, v) : out),
    remove: id && (() => send({ ...rec, deleted: true })), removeNote: f.removeNote,
    done: r => { f.done?.(r); done?.(); },
  });
}

/** Kurze Meldung am unteren Rand. */
function toast(text) {
  if (!text) return;
  document.querySelectorAll('.toast').forEach(x => x.remove());
  const t = Object.assign(document.createElement('div'), { className: 'toast', textContent: text });
  t.setAttribute('role', 'status');
  document.body.append(t);
  setTimeout(() => t.remove(), 6000);
}
