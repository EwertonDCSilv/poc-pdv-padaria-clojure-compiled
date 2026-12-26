// Cliente da API JSON do servidor (tudo sob /api). O front decide a navegação:
// a API só responde recursos e status HTTP, nunca redireciona.

/** Erro de uma resposta 4xx/5xx: `status`, `code` (campo error) e `errors` (422). */
export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || defaultMessage(status));
    this.name = 'ApiError';
    this.status = status;
    this.code = body?.error ?? null;
    this.errors = body?.errors ?? {};
    this.body = body ?? null;
  }
}

function defaultMessage(status) {
  if (status === 401) return 'Sua sessão terminou. Entre de novo.';
  if (status === 403) return 'Esta ação exige o papel de administrador.';
  if (status === 404) return 'Não encontrado.';
  if (status === 422) return 'Confira os campos destacados.';
  if (status >= 500) return 'Erro no servidor. Tente de novo em instantes.';
  return 'Não foi possível concluir a ação.';
}

/** URL absoluta de um caminho da API ("/products?q=pão" -> /api/products?q=pão). */
export function apiUrl(path) {
  const origin = globalThis.location?.origin ?? 'http://localhost';
  const target = new URL(path, origin);
  if (target.origin !== origin) throw new Error('Endereço fora do painel.');
  target.pathname = '/api' + (target.pathname === '/' ? '' : target.pathname);
  return target.href;
}

// Token anti-CSRF da sessão: vem no corpo de /api/session e no header
// X-CSRF-Token das respostas autenticadas; vai em toda escrita.
let csrfToken = null;
let unauthenticated = null;

export function setCsrfToken(token) { csrfToken = token || null; }

/** Função chamada quando a API responde 401 unauthenticated (sessão expirou). */
export function onUnauthenticated(fn) { unauthenticated = fn; }

/**
 * Chama a API. `body` (objeto) vai como JSON. Devolve {status, data}; data é
 * null em 202/204. Respostas de erro viram ApiError.
 */
export async function api(path, { method = 'GET', body, signal } = {}) {
  const headers = new Headers({ Accept: 'application/json' });
  if (body !== undefined) headers.set('Content-Type', 'application/json');
  if (method !== 'GET' && csrfToken) headers.set('X-CSRF-Token', csrfToken);
  let response;
  try {
    response = await fetch(apiUrl(path), {
      method, headers, signal, credentials: 'same-origin',
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch (err) {
    if (err?.name === 'AbortError') throw err;
    throw new ApiError(0, { message: 'Sem conexão com o servidor.' });
  }
  const token = response.headers.get('x-csrf-token');
  if (token) csrfToken = token;
  const json = response.headers.get('content-type')?.includes('application/json');
  const data = json && response.status !== 204 ? await response.json() : null;
  if (!response.ok) {
    if (response.status === 401 && data?.error === 'unauthenticated' && unauthenticated) unauthenticated();
    throw new ApiError(response.status, data);
  }
  if (data?.csrf_token) csrfToken = data.csrf_token;
  return { status: response.status, data };
}
