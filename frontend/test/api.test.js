import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { requestPage } from '../src/api.js';

test('envia cookies e recebe erros de validação como dados de tela', async () => {
  const page = { page: 'product-form', user: { role: 'admin' }, data: { errors: { price: 'Preço inválido' } } };
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, 'http://localhost/api/products');
    assert.equal(init.credentials, 'same-origin');
    assert.equal(init.headers.get('Accept'), 'application/json');
    assert.equal(init.headers.get('Content-Type'), 'application/json');
    assert.equal(init.method, 'POST');
    assert.deepEqual(JSON.parse(init.body), { price: 'abc' });
    return { status: 422, url, headers: new Headers({ 'content-type': 'application/json; charset=utf-8' }), json: async () => page };
  });
  try {
    const result = await requestPage('http://localhost/products', { method: 'POST', body: new URLSearchParams({ price: 'abc' }) });
    assert.equal(result.status, 422);
    assert.equal(result.url, 'http://localhost/products');
    assert.deepEqual(result.page, page);
  } finally { fetch.mock.restore(); }
});

test('a navegação usa o destino da API sem colocar seu prefixo no histórico', async () => {
  const fetch = mock.method(globalThis, 'fetch', async url => {
    assert.equal(url, 'http://localhost/api/products?q=p%C3%A3o');
    return {
      status: 200,
      url: 'http://localhost/api/login?next=/products',
      headers: new Headers({ 'content-type': 'application/json' }),
      json: async () => ({ page: 'login', data: {} }),
    };
  });
  try {
    assert.equal((await requestPage('/products?q=pão')).url, 'http://localhost/login?next=/products');
    await assert.rejects(requestPage('https://example.com/login'), /fora do painel/);
    assert.equal(fetch.mock.callCount(), 1);
  } finally { fetch.mock.restore(); }
});

test('falha de servidor não tenta tratar HTML como dados de tela', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => ({ headers: new Headers({ 'content-type': 'text/html' }) }));
  try { await assert.rejects(requestPage('/products'), /carregar os dados do servidor/); }
  finally { fetch.mock.restore(); }
});

test('rejeita JSON fora do contrato do painel', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => ({ headers: new Headers({ 'content-type': 'application/json' }), json: async () => ({ error: 'indisponível' }) }));
  try { await assert.rejects(requestPage('/products'), /resposta inválida/); }
  finally { fetch.mock.restore(); }
});

test('guarda o token anti-CSRF da resposta e o reenvia só em POST', async () => {
  const token = 'a'.repeat(64);
  const page = { page: 'dashboard', data: {} };
  const seen = [];
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    seen.push([init.method ?? 'GET', init.headers.get('X-CSRF-Token')]);
    return { status: 200, url, headers: new Headers({ 'content-type': 'application/json', 'x-csrf-token': token }), json: async () => page };
  });
  try {
    await requestPage('/dashboard');
    await requestPage('/dashboard');
    await requestPage('/products', { method: 'POST', body: new URLSearchParams({ name: 'x' }) });
    assert.deepEqual(seen, [['GET', null], ['GET', null], ['POST', token]]);
  } finally { fetch.mock.restore(); }
});
