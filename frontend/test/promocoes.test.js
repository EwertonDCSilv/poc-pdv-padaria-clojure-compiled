import assert from 'node:assert/strict';
import test from 'node:test';
import { aplicar, regraDoProduto, vigente } from '../src/promocoes.js';

const leve3 = { nome: 'Leve 3 sonhos, pague 2', tipo: 'leve_pague', produto_id: 3, leve: 3, pague: 2, regra: 'Leve 3, pague 2' };
const fimDoDia = { nome: 'Pão do fim do dia', tipo: 'horario', categoria: 'Pães', percentual: '30.00', hora_inicio: 18, hora_fim: 20, regra: '30% das 18h às 20h' };

test('vigência por horário (fim exclusivo) e por data', () => {
  assert.deepEqual([17, 18, 19, 20].map(h => vigente(fimDoDia, '2026-12-10', h)), [false, true, true, false]);
  const datada = { ...leve3, inicio: '2026-12-10', fim: '2026-12-11' };
  assert.deepEqual(['2026-12-09', '2026-12-10', '2026-12-11', '2026-12-12'].map(d => vigente(datada, d, 9)), [false, true, true, false]);
  assert.equal(vigente({ ...leve3, ativa: false }, '2026-12-10', 9), false);
});

test('mesmos descontos do servidor: leve 3 pague 2 e 30% nos pães às 19h', () => {
  const itens = aplicar([
    { produto_id: 1, categoria: 'Pães', quantidade: 10, preco: 90 },
    { produto_id: 3, categoria: 'Doces', quantidade: 7, preco: 400 },
  ], [leve3, fimDoDia], '2026-12-10', 19);
  assert.deepEqual(itens.map(i => [i.desconto, i.promocao]), [[270, 'Pão do fim do dia'], [800, 'Leve 3 sonhos, pague 2']]);
});

test('cada item fica com a promoção de maior desconto', () => {
  const tudo = { nome: 'Tudo 10%', tipo: 'horario', percentual: '10', hora_inicio: 0, hora_fim: 24 };
  const [item] = aplicar([{ produto_id: 3, categoria: 'Doces', quantidade: 3, preco: 400 }], [tudo, leve3], '2026-12-10', 8);
  assert.deepEqual([item.desconto, item.promocao], [400, 'Leve 3 sonhos, pague 2']);
});

test('selo do catálogo mostra a regra válida do produto', () => {
  assert.equal(regraDoProduto({ id: 7, categoria: 'Pães' }, [fimDoDia], '2026-12-10', 18), '30% das 18h às 20h');
  assert.equal(regraDoProduto({ id: 7, categoria: 'Pães' }, [fimDoDia], '2026-12-10', 12), null);
});
