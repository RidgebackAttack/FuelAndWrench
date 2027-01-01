// Felder und Prüfungen je Art von Eintrag, mit denselben Angaben wie in der App.
// Nutzt die Hilfen aus base.js und das Gerüst aus dialog.js.
'use strict';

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
      ...(!isNew && previousTrip(v, id) ? [mergeField(v, id)] : []), ...(!isNew && S.routeOf[id] ? [splitField(v, id)] : []),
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
  new FormDialog({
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
