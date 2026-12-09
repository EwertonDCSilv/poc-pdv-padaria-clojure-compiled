import { test, mock } from 'node:test';
import assert from 'node:assert/strict';
import { requestPage } from '../src/api.js';

test('envia cookies e recebe erros de validação como dados de tela', async () => {
  const page = { pagina: 'produto-form', usuario: { papel: 'admin' }, dados: { erros: { preco: 'Preço inválido' } } };
  const fetch = mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, 'http://localhost/produtos');
    assert.equal(init.credentials, 'same-origin');
    assert.equal(init.headers.Accept, 'application/json');
    assert.equal(init.method, 'POST');
    assert.equal(init.body.get('preco'), 'abc');
    return { status: 422, url, headers: new Headers({ 'content-type': 'application/json; charset=utf-8' }), json: async () => page };
  });
  try {
    const result = await requestPage('http://localhost/produtos', { method: 'POST', body: new URLSearchParams({ preco: 'abc' }) });
    assert.equal(result.status, 422);
    assert.deepEqual(result.page, page);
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
