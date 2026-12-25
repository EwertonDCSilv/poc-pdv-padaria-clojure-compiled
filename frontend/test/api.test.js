import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { api, ApiError, apiUrl, onUnauthenticated, setCsrfToken } from '../src/api.js';

const json = (status, body, headers = {}) => ({
  status, ok: status >= 200 && status < 300,
  headers: new Headers({ 'content-type': 'application/json; charset=utf-8', ...headers }),
  json: async () => body,
});

test('caminhos vão para /api e não saem do painel', () => {
  assert.equal(apiUrl('/products?q=pão'), 'http://localhost/api/products?q=p%C3%A3o');
  assert.equal(apiUrl('/'), 'http://localhost/api');
  assert.throws(() => apiUrl('https://example.com/products'), /fora do painel/);
});

test('envia JSON com cookie e devolve status e dados', async () => {
  setCsrfToken(null);
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, 'http://localhost/api/products');
    assert.equal(init.method, 'POST');
    assert.equal(init.credentials, 'same-origin');
    assert.equal(init.headers.get('Accept'), 'application/json');
    assert.equal(init.headers.get('Content-Type'), 'application/json');
    assert.deepEqual(JSON.parse(init.body), { name: 'Sonho', price: '4,50' });
    return json(201, { product: { id: 7 } });
  });
  try {
    assert.deepEqual(await api('/products', { method: 'POST', body: { name: 'Sonho', price: '4,50' } }), { status: 201, data: { product: { id: 7 } } });
  } finally { fetch.mock.restore(); }
});

test('422 vira ApiError com os erros de campo', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => json(422, { error: 'validation', errors: { price: 'Preço inválido' } }));
  try {
    await assert.rejects(api('/products', { method: 'POST', body: {} }), err => {
      assert.ok(err instanceof ApiError);
      assert.equal(err.status, 422);
      assert.equal(err.code, 'validation');
      assert.deepEqual(err.errors, { price: 'Preço inválido' });
      return true;
    });
  } finally { fetch.mock.restore(); }
});

test('409 usa a mensagem do servidor', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => json(409, { error: 'terminal-required', message: 'Escolha o terminal deste PDV.' }));
  try {
    await assert.rejects(api('/register'), { status: 409, code: 'terminal-required', message: 'Escolha o terminal deste PDV.' });
  } finally { fetch.mock.restore(); }
});

test('204 e 202 voltam sem corpo', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => ({ status: 204, ok: true, headers: new Headers(), json: async () => { throw new Error('sem corpo'); } }));
  try { assert.deepEqual(await api('/users/3', { method: 'DELETE' }), { status: 204, data: null }); }
  finally { fetch.mock.restore(); }
});

test('401 unauthenticated avisa o app para levar ao login', async () => {
  let called = 0;
  onUnauthenticated(() => { called += 1; });
  const fetch = mock.method(globalThis, 'fetch', async () => json(401, { error: 'unauthenticated' }));
  try {
    await assert.rejects(api('/dashboard'), { status: 401 });
    assert.equal(called, 1);
  } finally { fetch.mock.restore(); onUnauthenticated(null); }
});

test('senha errada (401 invalid-credentials) não derruba a sessão', async () => {
  let called = 0;
  onUnauthenticated(() => { called += 1; });
  const fetch = mock.method(globalThis, 'fetch', async () => json(401, { error: 'invalid-credentials', message: 'E-mail ou senha inválidos.' }));
  try {
    await assert.rejects(api('/session', { method: 'POST', body: {} }), { message: 'E-mail ou senha inválidos.' });
    assert.equal(called, 0);
  } finally { fetch.mock.restore(); onUnauthenticated(null); }
});

test('guarda o token anti-CSRF da sessão e do header e o envia só em escritas', async () => {
  setCsrfToken(null);
  const seen = [];
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    seen.push([init.method, init.headers.get('X-CSRF-Token')]);
    if (url.endsWith('/session')) return json(200, { user: { id: 1 }, csrf_token: 'a'.repeat(64) });
    return json(200, {}, { 'x-csrf-token': 'b'.repeat(64) });
  });
  try {
    await api('/session');
    await api('/products', { method: 'PUT', body: {} });
    await api('/dashboard');
    await api('/products/3', { method: 'DELETE' });
    assert.deepEqual(seen, [['GET', null], ['PUT', 'a'.repeat(64)], ['GET', null], ['DELETE', 'b'.repeat(64)]]);
  } finally { fetch.mock.restore(); setCsrfToken(null); }
});

test('falha de rede vira ApiError legível', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => { throw new TypeError('fetch failed'); });
  try { await assert.rejects(api('/products'), { status: 0, message: 'Sem conexão com o servidor.' }); }
  finally { fetch.mock.restore(); }
});
