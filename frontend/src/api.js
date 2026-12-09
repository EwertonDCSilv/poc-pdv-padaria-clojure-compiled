export async function requestPage(url, init = {}) {
  const response = await fetch(url, {
    ...init,
    credentials: 'same-origin',
    headers: { ...init.headers, Accept: 'application/json' },
  });
  if (!response.headers.get('content-type')?.includes('application/json')) {
    throw new Error('Não foi possível carregar os dados do servidor.');
  }
  const page = await response.json();
  if (!page.pagina || !page.dados) throw new Error('O servidor retornou uma resposta inválida.');
  return { page, status: response.status, url: response.url };
}
