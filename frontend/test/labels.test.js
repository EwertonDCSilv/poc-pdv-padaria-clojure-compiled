import { test } from 'node:test';
import assert from 'node:assert/strict';
import { addDays, dayLabel, describePromotion, formatCnpj, localDateTime, longDate, shortPercent, statusLabel, todayIso } from '../src/labels.js';

test('datas no fuso da padaria', () => {
  assert.equal(todayIso(new Date('2026-12-26T02:00:00Z')), '2026-12-25');
  assert.equal(addDays('2026-12-31', 1), '2027-01-01');
  assert.equal(addDays('2026-03-01', -1), '2026-02-28');
  assert.equal(localDateTime('2026-12-10T14:30'), '10/12/2026 14:30');
  assert.equal(longDate('2026-12-25'), 'Sexta-feira, 25 de dezembro de 2026');
});

test('nome do dia na agenda', () => {
  assert.equal(dayLabel('2026-12-25', '2026-12-25'), 'Hoje');
  assert.equal(dayLabel('2026-12-26', '2026-12-25'), 'Amanhã');
  assert.equal(dayLabel('2026-12-24', '2026-12-25'), 'Ontem');
  assert.equal(dayLabel('2026-12-28', '2026-12-25'), 'Segunda-feira, 28 de dezembro de 2026');
});

test('regras de promoção como o servidor descrevia', () => {
  assert.equal(shortPercent('30.00'), '30');
  assert.equal(shortPercent('12.50'), '12,5');
  assert.equal(describePromotion({ kind: 'buy_x_pay_y', buy: 3, pay: 2 }), 'Leve 3, pague 2');
  assert.equal(describePromotion({ kind: 'hours', percent: '30.00', start_hour: 18, end_hour: 20 }), '30% das 18h às 20h');
});

test('CNPJ e status', () => {
  assert.equal(formatCnpj('11222333000181'), '11.222.333/0001-81');
  assert.equal(formatCnpj(''), '');
  assert.equal(statusLabel('CANCELLED'), 'CANCELADA');
  assert.equal(statusLabel('CANCELLED', true), 'CANCELADO');
  assert.equal(statusLabel('IN_PRODUCTION'), 'EM PRODUÇÃO');
});
