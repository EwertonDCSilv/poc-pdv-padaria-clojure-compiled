import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { requestPage } from '../src/api.js';

test('envia cookies e recebe erros de validação como dados de tela', async () => {
  const page = { pagina: 'produto-form', usuario: { papel: 'admin' }, dados: { erros: { preco: 'Preço inválido' } } };
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, 'http://localhost/api/produtos');
    assert.equal(init.credentials, 'same-origin');
    assert.equal(init.headers.get('Accept'), 'application/json');
    assert.equal(init.headers.get('Content-Type'), 'application/json');
    assert.equal(init.method, 'POST');
    assert.deepEqual(JSON.parse(init.body), { preco: 'abc' });
    return { status: 422, url, headers: new Headers({ 'content-type': 'application/json; charset=utf-8' }), json: async () => page };
  });
  try {
    const result = await requestPage('http://localhost/produtos', { method: 'POST', body: new URLSearchParams({ preco: 'abc' }) });
    assert.equal(result.status, 422);
    assert.equal(result.url, 'http://localhost/produtos');
    assert.deepEqual(result.page, page);
  } finally { fetch.mock.restore(); }
});

test('a navegação usa o destino da API sem colocar seu prefixo no histórico', async () => {
  const fetch = mock.method(globalThis, 'fetch', async url => {
    assert.equal(url, 'http://localhost/api/produtos?q=p%C3%A3o');
    return {
      status: 200,
      url: 'http://localhost/api/login?proximo=/produtos',
      headers: new Headers({ 'content-type': 'application/json' }),
      json: async () => ({ pagina: 'login', dados: {} }),
    };
  });
  try {
    assert.equal((await requestPage('/produtos?q=pão')).url, 'http://localhost/login?proximo=/produtos');
    await assert.rejects(requestPage('https://example.com/login'), /fora do painel/);
    assert.equal(fetch.mock.callCount(), 1);
  } finally { fetch.mock.restore(); }
});

test('falha de servidor não tenta tratar HTML como dados de tela', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => ({ headers: new Headers({ 'content-type': 'text/html' }) }));
  try { await assert.rejects(requestPage('/produtos'), /carregar os dados do servidor/); }
  finally { fetch.mock.restore(); }
});

test('rejeita JSON fora do contrato do painel', async () => {
  const fetch = mock.method(globalThis, 'fetch', async () => ({ headers: new Headers({ 'content-type': 'application/json' }), json: async () => ({ erro: 'indisponível' }) }));
  try { await assert.rejects(requestPage('/produtos'), /resposta inválida/); }
  finally { fetch.mock.restore(); }
});

test('guarda o token anti-CSRF da resposta e o reenvia só em POST', async () => {
  const token = 'a'.repeat(64);
  const page = { pagina: 'painel', dados: {} };
  const vistos = [];
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    vistos.push([init.method ?? 'GET', init.headers.get('X-CSRF-Token')]);
    return { status: 200, url, headers: new Headers({ 'content-type': 'application/json', 'x-csrf-token': token }), json: async () => page };
  });
  try {
    await requestPage('/painel');
    await requestPage('/painel');
    await requestPage('/produtos', { method: 'POST', body: new URLSearchParams({ nome: 'x' }) });
    assert.deepEqual(vistos, [['GET', null], ['GET', null], ['POST', token]]);
  } finally { fetch.mock.restore(); }
});
