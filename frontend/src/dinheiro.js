/** Value typed as 4,50 / 4.5 / 1.234,50 converted to integer cents; NaN when invalid. */
export function centavos(text) {
  const clean = String(text ?? '').trim().replace(/\.(?=\d{3}(\D|$))/g, '').replace(',', '.');
  if (!/^\d+(\.\d{1,2})?$/.test(clean)) return NaN;
  return Math.round(Number(clean) * 100);
}

/** Discount preview in cents: "2,00" (value) or "10%" (of subtotal). Invalid text counts as 0; the server validates. */
export function descontoCentavos(text, subtotal) {
  const t = String(text || '').trim();
  const pct = t.match(/^(\d{1,3}(?:[.,]\d)?)\s*%$/);
  if (pct) return Math.round((subtotal * Number(pct[1].replace(',', '.'))) / 100);
  const v = centavos(t);
  return Number.isNaN(v) ? 0 : v;
}
