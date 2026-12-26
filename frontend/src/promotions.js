/**
 * Promotion preview for the PDV, mirroring bakery.model.promotion. The server
 * recomputes every discount when the sale is registered; this only shows the
 * cashier what to expect. Amounts are integer cents.
 */
import { describePromotion } from './labels.js';

/** True when promotion `p` is valid on `day` (YYYY-MM-DD) at `hour` (0-23). */
export function effective(p, day, hour) {
  if (p.active === false) return false;
  if (p.starts_on && day < p.starts_on) return false;
  if (p.ends_on && day > p.ends_on) return false;
  return p.kind !== 'hours' || (p.start_hour <= hour && hour < p.end_hour);
}

function covers(p, item) {
  if (p.product_id) return p.product_id === item.product_id;
  if (p.category) return p.category === item.category;
  return p.kind === 'hours';
}

/** Discount in cents that `p` gives to `item` ({quantidade, preco: cents}). */
export function itemDiscount(p, item) {
  if (p.kind === 'buy_x_pay_y') return Math.floor(item.quantity / p.buy) * (p.buy - p.pay) * item.price;
  return Math.round((item.quantity * item.price * Number(p.percent)) / 100);
}

/** Each item with `discount` (cents) and `promotion` (name or null), using the best valid promotion. */
export function applyPromotions(items, promotions, day, hour) {
  const valid = promotions.filter(p => effective(p, day, hour));
  return items.map(item => {
    let best = null;
    for (const p of valid) {
      if (!covers(p, item)) continue;
      const discount = itemDiscount(p, item);
      if (discount > 0 && (!best || discount > best.discount)) best = { discount, promotion: p.name };
    }
    return { ...item, discount: best?.discount ?? 0, promotion: best?.promotion ?? null };
  });
}

/** Rule text of the valid promotion covering a product, for the catalog badge. */
export function productRule(product, promotions, day, hour) {
  const item = { product_id: product.id, category: product.category };
  const p = promotions.find(x => effective(x, day, hour) && covers(x, item));
  return p ? describePromotion(p) : null;
}
