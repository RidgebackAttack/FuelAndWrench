// Garage – Fahrzeuge anlegen und bearbeiten: Angaben, Fotos mit Ausschnitten, Steckbrief und Dokumente.
'use strict';

// ---------------- Fotos ----------------
/** Ausschnitt „x,y,Zoom“ der App: x und y von -1 bis 1, Zoom 1 bis 5. */
const parsePos = s => { const p = (s || '').split(',').map(Number); return p.length === 3 && p.every(n => !isNaN(n)) ? { x: p[0], y: p[1], zoom: p[2] } : { x: 0, y: 0, zoom: 1 }; };
/** Lage des Bildes im Rahmen, gleichbedeutend mit photoRect der App: vergrößertes Bild, verschoben um den halben Spielraum. */
const posStyle = s => { const { x, y, zoom: z } = parsePos(s);
  return `width:${z * 100}%;height:${z * 100}%;left:${(z - 1) * (x - 1) * 50}%;top:${(z - 1) * (y - 1) * 50}%;object-position:${(1 - x) * 50}% ${(1 - y) * 50}%`; };
const PHOTO_MODES = { open: 'Bei jedem Öffnen', return: 'Bei Rückkehr zur Liste', timed: 'Diashow', daily: 'Einmal am Tag' };

/** Eingabe „Fotos“: hinzufügen, Hauptbild wählen, Ausschnitt für große Ansicht und Miniatur mit Maus oder Finger ziehen. */
function photoField(v) {
  const list = (S.photosOf[v.id] || []).map(p => ({ ...p, version: +p.name.replace(/^.*_(\d+)\.jpg$/, '$1') }));
  let at = 0, [order, mode, seconds] = (v.photoOrder || 'random').split(';');
  mode = PHOTO_MODES[mode] ? mode : 'open'; seconds = +seconds || 60; order = order === 'sequence' ? order : 'random';
  return field('photos', 'Fotos', 'custom', { wide: true, mount: (box, ctx) => {
    const draw = () => {
      const p = list[at];
      const frame = (key, title) => `<figure class="crop ${key}"><div class="frame" data-crop="${key}"><img src="${fileUrl('photos', p.name)}" alt="" draggable="false" style="${posStyle(p[key])}"></div>
        <figcaption>${title}<input type="range" min="1" max="5" step="0.05" value="${parsePos(p[key]).zoom}" data-zoom="${key}" aria-label="Zoom ${title}"></figcaption></figure>`;
      box.innerHTML = (p ? `<div class="crops">${frame('large', 'Große Ansicht')}${frame('thumb', 'Miniatur')}</div><p class="hint">Bild im Rahmen verschieben, mit dem Regler vergrößern.</p>` : '') +
        `<div class="photo-row">${list.map((x, i) => `<button type="button" class="mini${i === at ? ' on' : ''}" data-at="${i}" aria-label="Foto ${i + 1}"><img src="${fileUrl('photos', x.name)}" alt="" style="${posStyle(x.thumb)}"></button>`).join('')}
          <label class="mini add" title="Foto hinzufügen">+<input type="file" accept="image/*" multiple aria-label="Foto hinzufügen"></label>
          ${p ? `<span class="actions">${at ? '<button type="button" class="btn small" data-main>Als Hauptbild</button>' : ''}<button type="button" class="btn small danger" data-drop>Entfernen</button></span>` : ''}</div>` +
        (list.length > 1 ? `<div class="grid"><label>Bildwechsel in der App<select data-mode>${Object.entries(PHOTO_MODES).map(([k, t]) => `<option value="${k}" ${k === mode ? 'selected' : ''}>${t}</option>`).join('')}</select></label>
          <label>Reihenfolge<select data-order><option value="random">Zufällig</option><option value="sequence" ${order === 'sequence' ? 'selected' : ''}>Nacheinander</option></select></label>
          ${mode === 'timed' ? `<label>Wechsel alle<select data-seconds>${[10, 30, 60, 300].map(s => `<option value="${s}" ${s === seconds ? 'selected' : ''}>${s < 60 ? s + ' Sekunden' : s / 60 + (s === 60 ? ' Minute' : ' Minuten')}</option>`).join('')}</select></label>` : ''}</div>` : '');
      box.querySelectorAll('[data-at]').forEach(b => b.addEventListener('click', () => { at = +b.dataset.at; draw(); }));
      box.querySelector('[data-main]')?.addEventListener('click', () => { list.unshift(...list.splice(at, 1)); at = 0; draw(); });
      box.querySelector('[data-drop]')?.addEventListener('click', () => { list.splice(at, 1); at = Math.max(0, at - 1); draw(); });
      box.querySelector('[data-mode]')?.addEventListener('change', e => { mode = e.target.value; draw(); });
      box.querySelector('[data-order]')?.addEventListener('change', e => { order = e.target.value; });
      box.querySelector('[data-seconds]')?.addEventListener('change', e => { seconds = +e.target.value; });
      box.querySelectorAll('[data-crop]').forEach(f => bindCrop(f, p, f.dataset.crop, box));
      box.querySelector('input[type=file]').addEventListener('change', async e => {
        const picked = [...e.target.files];
        try {
          for (const file of picked) {
            ctx.fail('Foto wird geladen …');
            const { version } = await api(`/api/web/vehicles/${encodeURIComponent(v.id)}/photos`, { method: 'POST', body: await shrink(file, 1280), headers: BINARY });
            list.push({ version, name: `${v.id}_${version}.jpg`, large: '0,0,1', thumb: '0,0,1' });
          }
          ctx.fail(''); at = list.length - 1; draw();
        } catch (err) { ctx.fail(err.message); }
      });
    };
    draw();
    return () => {
      const [m, ...rest] = list;
      return { photoVersion: m?.version || 0, photoLargePos: m?.large || '0,0,1', photoThumbPos: m?.thumb || '0,0,1',
        extraPhotos: rest.map(x => `${x.version}|${x.thumb}|${x.large}`).join(';'), photoOrder: `${order};${mode};${seconds}` };
    };
  } });
}
function bindCrop(frame, p, key, box) {
  const img = frame.firstElementChild, zoom = box.querySelector(`[data-zoom=${key}]`), clamp = (x, a, b) => Math.min(b, Math.max(a, x));
  const set = pos => { p[key] = `${+pos.x.toFixed(4)},${+pos.y.toFixed(4)},${pos.zoom}`; img.style.cssText = posStyle(p[key]); };
  zoom.addEventListener('input', () => set({ ...parsePos(p[key]), zoom: +zoom.value }));
  frame.addEventListener('pointerdown', e => {
    e.preventDefault();
    frame.setPointerCapture(e.pointerId);
    const from = parsePos(p[key]), w = frame.clientWidth, h = frame.clientHeight, s = Math.max(w / img.naturalWidth, h / img.naturalHeight) * from.zoom;
    const mx = (img.naturalWidth * s - w) / 2, my = (img.naturalHeight * s - h) / 2;
    const move = m => set({ zoom: from.zoom, x: mx > 1 ? clamp(from.x + (m.clientX - e.clientX) / mx, -1, 1) : 0, y: my > 1 ? clamp(from.y + (m.clientY - e.clientY) / my, -1, 1) : 0 });
    frame.addEventListener('pointermove', move);
    frame.addEventListener('lostpointercapture', () => frame.removeEventListener('pointermove', move), { once: true });
  });
}

// ---------------- Fahrzeug ----------------
const MONTHS = Object.fromEntries([...Array(12)].map((_, i) => [pad(i + 1), new Date(2024, i, 1).toLocaleDateString('de-DE', { month: 'long' })]));
const CURRENCIES = ['€', 'DKK', '£', '$', 'CHF', 'SEK', 'NOK', 'PLN', 'CZK'];
const NEW_VEHICLE = { name: '', plate: '', vehicleType: 'Auto', driveType: 'Verbrenner', defaultFuelType: 'Super E10', distanceUnit: 'km', volumeUnit: 'l', consumptionFormat: 'per100', currency: '€', photoOrder: 'random' };

function openVehicle(id = null) {
  const v = id ? vehicle(id) : { ...NEW_VEHICLE, id: uuid() };
  const hu = id && S.data.reminders.find(r => !r.deleted && r.vehicleId === id && (r.id === id + '-hu' || (r.intervalMonths > 0 && /\b(hu|tüv|tuv)\b/i.test(r.title))));
  const huDate = hu?.lastDoneDate && hu.intervalMonths ? (d => +new Date(d.setMonth(d.getMonth() + hu.intervalMonths)))(new Date(hu.lastDoneDate)) : 0;
  const [from, to] = (v.registration || '').split('-');
  const petrol = x => x.driveType !== 'Elektro', battery = x => ['Elektro', 'Plug-in-Hybrid'].includes(x.driveType), season = x => x.season === 'Saisonkennzeichen';
  const count = {};
  if (id) of(S.data.refuels, id).forEach(r => { if (r.fuelType && !S.options.fuels.includes(r.fuelType)) count[r.fuelType] = (count[r.fuelType] || 0) + 1; });
  const unknown = Object.entries(count).map(([name, n], i) => ({ name, n, key: 'unknown' + i }));
  const amount = x => ({ CNG: 'kg' }[x.defaultFuelType] || (x.volumeUnit === 'l' ? 'l' : 'gal'));
  new FormDialog({
    title: id ? 'Fahrzeug bearbeiten' : 'Fahrzeug anlegen', v, wide: true,
    rec: { ...v, driveType: v.driveType === 'Verbrenner' && v.defaultFuelType === ELECTRIC ? 'Elektro' : v.driveType, season: from ? 'Saisonkennzeichen' : 'Ganzjährig', regFrom: from || '03', regTo: to || '10', huDue: huDate },
    fields: [
      field('name', 'Name', 'text', { req: true }), field('plate', 'Kennzeichen'),
      photoField(v),
      field('vehicleType', 'Fahrzeugart', 'select', { req: true, opts: S.options.vehicleTypes }), field('driveType', 'Antrieb', 'select', { req: true, opts: S.options.driveTypes }),
      field('defaultFuelType', 'Üblicher Kraftstoff', 'select', { req: true, opts: S.options.fuels.filter(f => f !== ELECTRIC), show: petrol }),
      field('tankCapacity', x => `Tankinhalt (${amount(x)})`, 'dec', { digits: 1, empty: null, show: petrol }), field('batteryCapacity', 'Nutzbare Akkukapazität (kWh)', 'dec', { digits: 1, empty: null, show: battery }),
      ...unknown.map(u => field(u.key, `Unbekannte Sorte „${esc(u.name)}“ in ${nf(u.n)} Betankungen ersetzen durch`, 'select', { opts: S.options.fuels })),
      field('initialOdometer', x => `Kilometerstand bei Erfassungsbeginn (${x.distanceUnit})`, 'int'),
      ...(id ? [field('huDue', 'HU/TÜV fällig', 'date', { hint: 'Stellt die Erinnerung für die HU ein.' })] : []),
      field('season', 'Zulassung', 'select', { req: true, opts: ['Ganzjährig', 'Saisonkennzeichen'] }),
      field('regFrom', 'von', 'select', { req: true, opts: Object.keys(MONTHS).sort(), texts: MONTHS, show: season }), field('regTo', 'bis Ende', 'select', { req: true, opts: Object.keys(MONTHS).sort(), texts: MONTHS, show: season }),
      field('distanceUnit', 'Entfernung', 'select', { req: true, opts: ['km', 'mi'], texts: { km: 'Kilometer', mi: 'Meilen' } }),
      field('volumeUnit', 'Volumen', 'select', { req: true, opts: ['l', 'gal_us', 'gal_uk'], texts: { l: 'Liter', gal_us: 'US-Gallonen', gal_uk: 'UK-Gallonen' } }),
      field('consumptionFormat', 'Verbrauchsanzeige', 'select', { req: true, opts: ['per100', 'perUnit'], texts: { per100: 'Menge pro 100 (l/100 km)', perUnit: 'Strecke pro Menge (km/l, mpg)' } }),
      field('currency', 'Währung', 'select', { req: true, opts: CURRENCIES }),
      field('unitNote', 'Beim Speichern werden alle Betankungen, Kilometerstände und Erinnerungen dieses Fahrzeugs umgerechnet.', 'note', { show: x => id && (x.distanceUnit !== v.distanceUnit || x.volumeUnit !== v.volumeUnit) }),
      field('currencyNote', 'Beträge werden nicht umgerechnet, nur die Währungsangabe ändert sich.', 'note', { show: x => id && x.currency !== v.currency }),
      ...(id ? [field('archived', 'Archiviert, z. B. verkauft', 'bool', { hint: 'Bleibt mit allen Daten erhalten, steht aber unten und erinnert an nichts mehr.' })] : []),
    ],
    save: x => {
      const fuels = Object.fromEntries(unknown.filter(u => x[u.key]).map(u => [u.name, x[u.key]]));
      const out = { ...v, ...x.photos };
      for (const k of ['name', 'plate', 'vehicleType', 'driveType', 'defaultFuelType', 'tankCapacity', 'batteryCapacity', 'initialOdometer', 'distanceUnit', 'volumeUnit', 'consumptionFormat', 'currency']) out[k] = x[k];
      if (x.driveType === 'Elektro') Object.assign(out, { defaultFuelType: ELECTRIC, tankCapacity: null });
      else if (out.defaultFuelType === ELECTRIC) out.defaultFuelType = 'Super E10';
      return post('/api/web/vehicles', { vehicle: { ...out, archived: !!x.archived, registration: x.season === 'Saisonkennzeichen' ? `${x.regFrom}-${x.regTo}` : '' }, huDue: x.huDue && x.huDue !== huDate ? x.huDue : null, fuels });
    },
    remove: id && (() => api('/api/web/vehicles/' + encodeURIComponent(id), { method: 'DELETE' })),
    removeNote: 'Alle Betankungen, Fahrten, Einträge und Erinnerungen dieses Fahrzeugs werden auf allen Geräten gelöscht. Zum Aufbewahren schalten Sie stattdessen „Archiviert“ ein.',
    done: () => { if (!id) location.hash = href(v.id, 'uebersicht'); else if (vehicle(id)?.deleted) { location.hash = ''; parseHash(); render(); } },
  });
}

// ---------------- Steckbrief ----------------
const SPEC = { section: '#section', line: '#line', sub: '#sub', custom: 'custom' };
const isBreak = r => r.k === SPEC.section || r.k === SPEC.line;

function editSpecs(v) {
  const names = { ...S.options.specFields.Auto, ...S.options.specFields.Motorrad }, usual = S.options.specFields[v.vehicleType] || S.options.specFields.Auto;
  // Leerer Steckbrief: die üblichen Felder zum Ausfüllen anbieten; leer gebliebene werden nicht gespeichert
  const rows = S.summaries[v.id].specFields.map(f => ({ ...f }));
  if (!rows.length) rows.push(...Object.keys(usual).map(k => ({ k, v: '', label: '' })));
  const editor = field('fields', '', 'custom', { wide: true, mount: box => {
    /** Überschrift und Linie nehmen beim Verschieben alles bis zur nächsten mit. */
    const end = i => { if (!isBreak(rows[i])) return i + 1; let e = i + 1; while (e < rows.length && !isBreak(rows[e])) e++; return e; };
    const moveTo = (i, to) => { const n = end(i) - i; if (to >= i && to <= i + n) return; const part = rows.splice(i, n); rows.splice(to > i ? to - n : to, 0, ...part); draw(); };
    const step = (i, dir) => {
      if (!isBreak(rows[i])) { if (rows[i + dir]) moveTo(i, dir < 0 ? i - 1 : i + 2); return; }
      if (dir > 0) { const e = end(i); if (e < rows.length) moveTo(i, end(e)); return; }
      let p = i - 1; while (p > 0 && !isBreak(rows[p])) p--;
      if (i > 0) moveTo(i, Math.max(0, p));
    };
    const add = (row, focus = true) => { rows.push(row); draw(); if (focus) [...box.querySelectorAll('.srow')].pop().querySelector('input')?.focus(); };
    let dragged = null;
    function draw() {
      const free = Object.keys(names).filter(k => !rows.some(r => r.k === k));
      box.innerHTML = `<div class="srows">${rows.map((r, i) => {
        const kind = r.k === SPEC.section ? 'section' : r.k === SPEC.line ? 'line' : r.k === SPEC.sub ? 'sub' : 'entry';
        const input = (key, ph, list = '') => `<input data-key="${key}" value="${esc(r[key])}" placeholder="${ph}" aria-label="${ph}" ${list}>`;
        const body = kind === 'section' ? input('v', 'Überschrift, z. B. Hinterachsdifferential') : kind === 'sub' ? input('v', 'Zwischenüberschrift, z. B. Öl') : kind === 'line' ? '<hr aria-label="Linie">'
          : r.k === SPEC.custom ? input('label', 'Bezeichnung', 'list="specLabels"') + input('v', 'Wert') : `<span>${esc(names[r.k] || r.k)}</span>` + input('v', r.k === 'oil_spec' ? 'z. B. 5W-30, LL-04' : r.k.startsWith('tire_pressure') ? 'z. B. 2,5 bar' : 'Wert');
        return `<div class="srow ${kind}" data-i="${i}"><button type="button" class="grip" draggable="true" title="Ziehen oder mit den Pfeiltasten verschieben" aria-label="Verschieben">⠿</button>${body}<button type="button" class="link danger" data-remove aria-label="Entfernen">×</button></div>`;
      }).join('') || '<p class="muted">Noch leer.</p>'}</div>
      <datalist id="specLabels">${S.options.specLabels.map(x => `<option value="${esc(x)}">`).join('')}</datalist>
      <div class="actions">${free.length ? `<select data-add aria-label="Vorgegebenes Feld hinzufügen"><option value="">+ Vorgegebenes Feld</option>${free.map(k => `<option value="${k}">${esc(names[k])}</option>`).join('')}</select>` : ''}
        <button type="button" class="btn small" data-new-row="custom">+ Eigenes Feld</button><button type="button" class="btn small" data-new-row="section">+ Abschnitt</button>
        <button type="button" class="btn small" data-new-row="sub">+ Zwischenüberschrift</button><button type="button" class="btn small" data-new-row="line">+ Linie</button></div>`;
      box.querySelectorAll('.srow').forEach(el => {
        const i = +el.dataset.i, grip = el.querySelector('.grip');
        el.querySelectorAll('[data-key]').forEach(x => x.addEventListener('input', () => { rows[i][x.dataset.key] = x.value; }));
        el.querySelector('[data-remove]').addEventListener('click', () => { rows.splice(i, 1); draw(); });
        grip.addEventListener('dragstart', e => { dragged = i; e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', ''); e.dataTransfer.setDragImage(el, 10, 10); });
        grip.addEventListener('keydown', e => { const dir = { ArrowUp: -1, ArrowDown: 1 }[e.key]; if (!dir) return; e.preventDefault(); const r = rows[i]; step(i, dir); box.querySelectorAll('.grip')[rows.indexOf(r)].focus(); });
        // Finger: HTML-Ziehen gibt es dort nicht
        grip.addEventListener('touchmove', e => { e.preventDefault(); const t = document.elementFromPoint(e.touches[0].clientX, e.touches[0].clientY)?.closest('.srow'); mark(t); }, { passive: false });
        grip.addEventListener('touchend', () => { const t = box.querySelector('.srow.over'); if (t) moveTo(i, +t.dataset.i + (+t.dataset.i > i ? 1 : 0)); mark(null); });
        el.addEventListener('dragover', e => { if (dragged == null) return; e.preventDefault(); mark(el); });
        el.addEventListener('drop', e => { e.preventDefault(); const from = dragged; dragged = null; if (from != null) moveTo(from, i > from ? i + 1 : i); });
      });
      box.querySelector('[data-add]')?.addEventListener('change', e => add({ k: e.target.value, v: '', label: '' }));
      box.querySelectorAll('[data-new-row]').forEach(b => b.addEventListener('click', () => add({ k: SPEC[b.dataset.newRow], v: b.dataset.newRow === 'line' ? '—' : '', label: '' })));
    }
    const mark = el => box.querySelectorAll('.srow').forEach(x => x.classList.toggle('over', x === el));
    box.addEventListener('dragend', () => { dragged = null; mark(null); });
    draw();
    return () => rows.map((r, i) => r.k === SPEC.section && !r.v.trim() ? { ...r, v: end(i) > i + 1 ? 'Neuer Abschnitt' : '' } : r.k === SPEC.custom ? { ...r, label: r.label.trim() || 'Eigenes Feld', v: r.v.trim() } : { ...r, v: r.v.trim() });
  } });
  new FormDialog({
    title: 'Steckbrief bearbeiten', v, wide: true, rec: {}, fields: [editor],
    intro: 'Nur ausfüllen, was Sie brauchen. Die Reihenfolge hier ist auch die der Anzeige; ein Abschnitt nimmt seine Einträge beim Verschieben mit.',
    save: x => post(`/api/web/vehicles/${encodeURIComponent(v.id)}/specs`, { fields: x.fields }),
  });
}

// ---------------- Dokumente ----------------
function editDocument(v, doc = null) {
  const path = `/api/web/vehicles/${encodeURIComponent(v.id)}/documents`;
  new FormDialog({
    title: doc ? 'Dokument bearbeiten' : 'Dokument anlegen', v, rec: doc ? { ...doc, files: doc.files.join('|') } : { id: uuid(), type: S.options.documentTypes[0], title: '', date: 0, files: '' },
    fields: [
      field('type', 'Art', 'select', { req: true, opts: S.options.documentTypes }), field('date', 'Datum <span class="muted">(freiwillig)</span>', 'date'),
      field('title', x => x.type === 'Sonstiges' ? 'Bezeichnung' : 'Zusatz <span class="muted">(freiwillig)</span>', 'text', { wide: true }),
      field('files', 'Seiten', 'files', { hint: 'Jede Seite einzeln als Foto oder das Ganze als PDF.' }),
    ],
    save: x => { if (!x.files) throw new Error('Bitte mindestens eine Seite hinzufügen.'); return post(path, { id: x.id, type: x.type, title: x.title, date: x.date || null, files: x.files.split('|') }); },
    remove: doc && (() => api(`${path}/${encodeURIComponent(doc.id)}`, { method: 'DELETE' })),
  });
}
function bindDocs(v) {
  document.querySelectorAll('[data-doc]').forEach(b => b.addEventListener('click', () => {
    const d = S.summaries[v.id].documents[+b.dataset.doc];
    d.service ? openForm('service', d.service) : editDocument(v, d.doc);
  }));
}
