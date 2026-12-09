import assert from 'node:assert/strict';
import test from 'node:test';
import { centavos, descontoCentavos } from '../src/dinheiro.js';

test('centavos aceita vírgula, ponto decimal e milhar pt-BR', () => {
  assert.equal(centavos('4,50'), 450);
  assert.equal(centavos('4.5'), 450);
  assert.equal(centavos('1.234,56'), 123456);
  assert.equal(centavos(' 20 '), 2000);
});

test('centavos rejeita texto inválido', () => {
  assert.ok(Number.isNaN(centavos('')));
  assert.ok(Number.isNaN(centavos('abc')));
  assert.ok(Number.isNaN(centavos('1,234')));
});

test('desconto em valor ou percentual sobre o subtotal', () => {
  assert.equal(descontoCentavos('10%', 1800), 180);
  assert.equal(descontoCentavos('12,5 %', 1000), 125);
  assert.equal(descontoCentavos('2,00', 1800), 200);
  assert.equal(descontoCentavos('x', 1800), 0);
  assert.equal(descontoCentavos('', 1800), 0);
});
