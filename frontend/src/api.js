export function apiUrl(url) {
  const origin = globalThis.location?.origin ?? 'http://localhost';
  const target = new URL(url, origin);
  if (target.origin !== origin) throw new Error('Endereço fora do painel.');
  target.pathname = '/api' + target.pathname;
  return target;
}

export async function requestPage(url, init = {}) {
  const { body, ...options } = init;
  const headers = new Headers(options.headers);
  headers.set('Accept', 'application/json');
  if (body instanceof URLSearchParams) {
    headers.set('Content-Type', 'application/json');
  }
  const response = await fetch(apiUrl(url).href, {
    ...options,
    body: body instanceof URLSearchParams ? JSON.stringify(Object.fromEntries(body)) : body,
    credentials: 'same-origin',
    headers,
  });
  if (!response.headers.get('content-type')?.includes('application/json')) {
    throw new Error('Não foi possível carregar os dados do servidor.');
  }
  const page = await response.json();
  if (!page.pagina || !page.dados) throw new Error('O servidor retornou uma resposta inválida.');
  const destination = new URL(response.url);
  if (destination.pathname.startsWith('/api/')) destination.pathname = destination.pathname.slice(4);
  return { page, status: response.status, url: destination.href };
}
