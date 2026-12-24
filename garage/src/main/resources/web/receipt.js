// Garage – Bon lesen: Foto oder PDF an den eigenen Server, erkannte Werte ins Formular, Ausschnitt und Zahlen zum Nachbessern.
'use strict';

/** Eingabe über dem Betankungsformular. Ein Foto wird nur gelesen; ein PDF (digitaler Bon) kommt zusätzlich zu den Belegen. */
const receiptField = v => field('receipt', '', 'custom', { wide: true, mount: (box, ctx) => {
  const el = k => ctx.form.elements[k], targets = { amount: 'Menge', ppu: 'Preis', totalPrice: 'Betrag' };
  let bitmap = null, pdf = null, target = 'amount';
  box.innerHTML = `<label class="btn scan">${svg('M4 7V4h3M17 4h3v3M20 17v3h-3M7 20H4v-3M7 9h10M7 12h10M7 15h6', 18)} Bon lesen<input type="file" accept="image/*,application/pdf"></label><span class="muted scan-info">Foto oder PDF wählen. Gelesen wird auf Ihrem Server; ein PDF kommt auch zu den Belegen, ein Foto wird nicht gespeichert.</span><div class="scan-view" hidden></div>`;
  const info = t => { box.querySelector('.scan-info').textContent = t; }, view = box.querySelector('.scan-view');
  ctx.form.addEventListener('focusin', e => { if (targets[e.target.name]) target = e.target.name; });
  const put = (k, x) => { el(k).value = x; el(k).classList.add('read'); };

  async function read(area) {
    info('Wird gelesen …');
    try {
      const r = await api('/api/web/receipt/' + encodeURIComponent(v.id), { method: 'POST', body: pdf || await toJpeg(bitmap, 2400, area), headers: BINARY });
      const found = [];
      if (r.amount) { put('amount', plain(r.amount, 2)); found.push(`${nf(r.amount, 2)} ${amountUnit(v, r.fuelType || el('fuelType').value)}`); }
      if (r.price) put('ppu', plain(r.price, 3));
      if (r.total) { put('totalPrice', plain(r.total, 2)); found.push(nf(r.total, 2) + ' ' + (r.currency || v.currency)); }
      if (r.fuelType) { put('fuelType', r.fuelType); found.push(r.fuelType); }
      if (r.station) { put('stationBrand', r.station); found.push(r.station); }
      if (r.address) put('stationAddress', r.address);
      if (r.date) { put('timestamp', r.date + el('timestamp').value.slice(10)); found.push(date(+new Date(r.date + 'T12:00'))); }
      if (r.currency) { put('payCurrency', r.currency === currencyCode(v) ? '' : r.currency); }
      ctx.changed('payCurrency');
      info(found.length ? `Gelesen: ${found.join(' · ')}. Bitte prüfen und den Kilometerstand ergänzen.` : pdf ? 'Nichts Eindeutiges erkannt. Tippen Sie die Zahlen an.' : 'Nichts Eindeutiges erkannt. Markieren Sie auf dem Foto nur den Bon oder tippen Sie die Zahlen an.');
      view.querySelector('.nums').innerHTML = r.numbers.length ? `<span class="muted">Zahlen auf dem Bon – antippen setzt sie ins zuletzt benutzte Feld:</span>${r.numbers.map(n => `<button type="button" class="btn small" data-n="${n}">${String(n).replace('.', ',')}</button>`).join('')}` : '';
      view.querySelectorAll('[data-n]').forEach(b => b.addEventListener('click', () => { put(target, b.dataset.n.replace('.', ',')); ctx.changed(target); info(`${b.textContent} steht jetzt bei „${targets[target]}“.`); }));
    } catch (e) { info(e.message); }
  }

  box.querySelector('input').addEventListener('change', async e => {
    const file = e.target.files[0];
    if (!file) return;
    pdf = file.type === 'application/pdf' ? file : null;
    if (pdf) {
      ctx.attach('attachments', pdf);
      view.hidden = false;
      view.innerHTML = '<div class="nums actions"></div>';
      return read();
    }
    try { bitmap = await openImage(file); } catch (err) { return info(err.message); }
    view.hidden = false;
    view.innerHTML = '<div class="scan-photo"><canvas></canvas><i hidden></i></div><p class="hint">Falsch gelesen? Einen Rahmen um den Bon ziehen, dann wird nur dieser Teil gelesen.</p><div class="nums actions"></div>';
    const c = view.querySelector('canvas'), k = Math.min(1, 700 / Math.max(bitmap.width, bitmap.height));
    c.width = bitmap.width * k; c.height = bitmap.height * k;
    c.getContext('2d').drawImage(bitmap, 0, 0, c.width, c.height);
    bindSelection(view.querySelector('.scan-photo'), read);
    read();
  });
  return () => undefined;
} });

/** Rechteck auf dem Foto aufziehen; [done] bekommt es als Anteile von 0 bis 1. */
function bindSelection(box, done) {
  const mark = box.querySelector('i');
  box.addEventListener('pointerdown', e => {
    e.preventDefault();
    box.setPointerCapture(e.pointerId);
    const r = box.getBoundingClientRect(), at = m => [Math.min(1, Math.max(0, (m.clientX - r.left) / r.width)), Math.min(1, Math.max(0, (m.clientY - r.top) / r.height))];
    const [x0, y0] = at(e);
    let area = null;
    const move = m => {
      const [x, y] = at(m);
      area = { x: Math.min(x, x0), y: Math.min(y, y0), w: Math.abs(x - x0), h: Math.abs(y - y0) };
      mark.hidden = false;
      mark.style.cssText = `left:${area.x * 100}%;top:${area.y * 100}%;width:${area.w * 100}%;height:${area.h * 100}%`;
    };
    box.addEventListener('pointermove', move);
    box.addEventListener('lostpointercapture', () => { box.removeEventListener('pointermove', move); if (area?.w > .04 && area.h > .04) done(area); else mark.hidden = true; }, { once: true });
  });
}

/** Referenzkurs der EZB holen, wenn in fremder Währung bezahlt wurde; ein von Hand eingetragener Kurs bleibt. */
const rateFor = {};
async function loadRate(form, v, refresh) {
  const cur = form.elements.payCurrency.value, at = +new Date(form.elements.timestamp.value), key = `${cur}|${form.elements.timestamp.value.slice(0, 10)}`;
  if (!cur || isNaN(at) || form.dataset.rate === key || form.dataset.rate === 'hand') return;
  form.dataset.rate = key;
  const info = t => { form.dataset.rateInfo = t; refresh(); };
  info('Kurs wird geholt …');
  try {
    const r = rateFor[key + v.currency] ||= await api(`/api/web/rate?of=${cur}&own=${encodeURIComponent(currencyCode(v))}&at=${at}`);
    if (form.dataset.rate !== key) return;
    form.elements.fxRate.value = plain(r.rate, 4);
    info(`EZB-Kurs vom ${date(+new Date(r.date + 'T12:00'))}`);
  } catch (e) { if (form.dataset.rate === key) { form.dataset.rate = ''; info(e.message); } }
}
