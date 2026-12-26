import { test } from 'node:test';
import assert from 'node:assert/strict';
import { loginPath, match, queryString, safeNext } from '../src/router.js';

test('rotas com captura numérica', () => {
  assert.deepEqual(match('/products/:id', '/products/12'), { id: '12' });
  assert.deepEqual(match('/products/:id/edit', '/products/12/edit'), { id: '12' });
  assert.deepEqual(match('/products', '/products/'), {});
  assert.equal(match('/products/:id', '/products/new'), null);
  assert.equal(match('/products/:id', '/products/12/edit'), null);
  assert.equal(match('/orders', '/products'), null);
});

test('query string sem valores vazios', () => {
  assert.equal(queryString({ q: 'pão', status: '' }), '?q=p%C3%A3o');
  assert.equal(queryString({ status: null }), '');
});

test('login guarda o destino legível, sem %2F', () => {
  assert.equal(loginPath('/products/3'), '/login?next=/products/3');
  assert.equal(loginPath('/orders', '?status=CONFIRMED'), '/login?next=/orders?status=CONFIRMED');
  assert.equal(loginPath('/reports', '?from=2026-12-01&to=2026-12-10'), '/login?next=/reports?from=2026-12-01%26to=2026-12-10');
  assert.equal(loginPath('/dashboard'), '/login');
  assert.equal(loginPath('/'), '/login');
});

test('depois do login só vai para caminhos do painel', () => {
  assert.equal(safeNext('/products/3'), '/products/3');
  assert.equal(safeNext(new URLSearchParams('next=/reports?from=2026-12-01%26to=2026-12-10').get('next')), '/reports?from=2026-12-01&to=2026-12-10');
  assert.equal(safeNext('//evil.example'), '/dashboard');
  assert.equal(safeNext('https://evil.example'), '/dashboard');
  assert.equal(safeNext('/login'), '/dashboard');
  assert.equal(safeNext(null), '/dashboard');
});
