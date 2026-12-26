// Roteador do painel: History API, sem dependências. Cada navegação ganha uma
// `key` nova (a página remonta e recarrega) e pode levar um aviso (`flash`)
// que aparece no topo da página de destino.
import React, { useSyncExternalStore } from 'react';

const listeners = new Set();
let snapshot = read(0, null);

function read(key, flash) {
  const loc = globalThis.location ?? { pathname: '/', search: '' };
  return { key, flash, pathname: loc.pathname, search: loc.search };
}

function emit(key, flash) {
  snapshot = read(key, flash);
  listeners.forEach(fn => fn());
}

if (globalThis.addEventListener) {
  globalThis.addEventListener('popstate', () => emit(snapshot.key + 1, null));
}

/** Vai para `to` ("/products/3"); `flash` é {text, kind: 'ok'|'alert'}. */
export function navigate(to, { replace = false, flash = null } = {}) {
  globalThis.history?.[replace ? 'replaceState' : 'pushState'](null, '', to);
  emit(snapshot.key + 1, flash);
  globalThis.scrollTo?.(0, 0);
}

/** Mostra um aviso na página atual, sem navegar nem remontar a página. */
export function notify(text, kind = 'ok') {
  emit(snapshot.key, text ? { text, kind } : null);
}

function subscribe(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

/** {key, flash, pathname, search} da navegação atual. */
export function useLocation() {
  return useSyncExternalStore(subscribe, () => snapshot, () => snapshot);
}

/** Parâmetros de `pattern` ("/products/:id") em `pathname`, ou null. */
export function match(pattern, pathname) {
  const want = pattern.split('/').filter(Boolean);
  const got = pathname.split('/').filter(Boolean);
  if (want.length !== got.length) return null;
  const params = {};
  for (let i = 0; i < want.length; i++) {
    if (want[i].startsWith(':')) {
      if (!/^\d{1,18}$/.test(got[i])) return null;
      params[want[i].slice(1)] = got[i];
    } else if (want[i] !== got[i]) return null;
  }
  return params;
}

/** "?a=1&b=" a partir de um objeto, sem os valores vazios. */
export function queryString(values) {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(values)) if (v !== undefined && v !== null && String(v) !== '') q.set(k, v);
  const text = q.toString();
  return text ? `?${text}` : '';
}

/**
 * Endereço do login para quem caiu numa página sem sessão. O destino vai em
 * `next` legível (/login?next=/products/3); o painel e a raiz não precisam dele.
 */
export function loginPath(pathname, search = '') {
  const target = pathname + search;
  if (pathname === '/' || pathname === '/dashboard' || pathname === '/login') return '/login';
  return '/login?next=' + encodeURIComponent(target).replace(/%2F/g, '/').replace(/%3F/g, '?').replace(/%3D/g, '=');
}

/** Destino seguro depois do login: só caminhos internos do painel. */
export function safeNext(value) {
  return typeof value === 'string' && value.startsWith('/') && !value.startsWith('//') && !value.startsWith('/login') ? value : '/dashboard';
}

/** Link interno: navega pelo roteador; Ctrl/Cmd+clique abre nova aba normalmente. */
export function Link({ to, onClick, ...props }) {
  return React.createElement('a', {
    href: to,
    ...props,
    onClick: event => {
      onClick?.(event);
      if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
      event.preventDefault();
      navigate(to);
    },
  });
}
