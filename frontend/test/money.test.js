import assert from 'node:assert/strict';
import test from 'node:test';
import { cents, discountCents } from '../src/money.js';

test('centavos aceita vírgula, ponto decimal e milhar pt-BR', () => {
  assert.equal(cents('4,50'), 450);
  assert.equal(cents('4.5'), 450);
  assert.equal(cents('1.234,56'), 123456);
  assert.equal(cents(' 20 '), 2000);
});

test('centavos rejeita texto inválido', () => {
  assert.ok(Number.isNaN(cents('')));
  assert.ok(Number.isNaN(cents('abc')));
  assert.ok(Number.isNaN(cents('1,234')));
});

test('desconto em valor ou percentual sobre o subtotal', () => {
  assert.equal(discountCents('10%', 1800), 180);
  assert.equal(discountCents('12,5 %', 1000), 125);
  assert.equal(discountCents('2,00', 1800), 200);
  assert.equal(discountCents('x', 1800), 0);
  assert.equal(discountCents('', 1800), 0);
});
