import assert from 'node:assert/strict';
import test from 'node:test';
import { applyPromotions, productRule, effective } from '../src/promotions.js';

const buy3 = { name: 'Leve 3 sonhos, pague 2', kind: 'buy_x_pay_y', product_id: 3, buy: 3, pay: 2, rule: 'Leve 3, pague 2' };
const endOfDay = { name: 'Pão do fim do dia', kind: 'hours', category: 'Pães', percent: '30.00', start_hour: 18, end_hour: 20, rule: '30% das 18h às 20h' };

test('vigência por horário (fim exclusivo) e por data', () => {
  assert.deepEqual([17, 18, 19, 20].map(h => effective(endOfDay, '2026-12-10', h)), [false, true, true, false]);
  const dated = { ...buy3, starts_on: '2026-12-10', ends_on: '2026-12-11' };
  assert.deepEqual(['2026-12-09', '2026-12-10', '2026-12-11', '2026-12-12'].map(d => effective(dated, d, 9)), [false, true, true, false]);
  assert.equal(effective({ ...buy3, active: false }, '2026-12-10', 9), false);
});

test('mesmos descontos do servidor: leve 3 pague 2 e 30% nos pães às 19h', () => {
  const items = applyPromotions([
    { product_id: 1, category: 'Pães', quantity: 10, price: 90 },
    { product_id: 3, category: 'Doces', quantity: 7, price: 400 },
  ], [buy3, endOfDay], '2026-12-10', 19);
  assert.deepEqual(items.map(i => [i.discount, i.promotion]), [[270, 'Pão do fim do dia'], [800, 'Leve 3 sonhos, pague 2']]);
});

test('cada item fica com a promoção de maior desconto', () => {
  const all = { name: 'Tudo 10%', kind: 'hours', percent: '10', start_hour: 0, end_hour: 24 };
  const [item] = applyPromotions([{ product_id: 3, category: 'Doces', quantity: 3, price: 400 }], [all, buy3], '2026-12-10', 8);
  assert.deepEqual([item.discount, item.promotion], [400, 'Leve 3 sonhos, pague 2']);
});

test('selo do catálogo mostra a regra válida do produto', () => {
  assert.equal(productRule({ id: 7, category: 'Pães' }, [endOfDay], '2026-12-10', 18), '30% das 18h às 20h');
  assert.equal(productRule({ id: 7, category: 'Pães' }, [endOfDay], '2026-12-10', 12), null);
});
