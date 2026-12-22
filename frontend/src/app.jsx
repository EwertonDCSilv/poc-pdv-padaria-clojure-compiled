import React, { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './app.css';
import { Page, titleOf } from './pages.jsx';
import { requestPage } from './api.js';

const paths = {
  bread: <><path d="M8 5a4 4 0 0 1 8 0 4 4 0 0 1 3 7v7H5v-7a4 4 0 0 1 3-7Z"/><path d="m9 10 1 3m4-3 1 3M5 16h14"/></>,
  products: <><path d="m12 3 9 5-9 5-9-5 9-5ZM3 8v9l9 5 9-5V8M12 13v9"/><path d="m7 5 9 5"/></>,
  orders: <><rect x="5" y="4" width="14" height="17" rx="2"/><path d="M9 3h6v3H9zM9 11h6m-6 5h4"/></>,
  users: <><circle cx="9" cy="8" r="3"/><path d="M3 21v-3a6 6 0 0 1 12 0v3m1-16a3 3 0 0 1 0 6m3 10v-3a6 6 0 0 0-2-4"/></>,
  home: <><path d="M4 11 12 4l8 7v9h-5v-6H9v6H4Z"/></>,
  register: <><rect x="3" y="10" width="18" height="10" rx="2"/><path d="M7 10V5h8v5M7 15h4m4 0h2"/></>,
  cake: <><path d="M4 20h16v-7H4Z"/><path d="M4 16c2 1.5 4 1.5 5.3 0 1.4 1.5 4 1.5 5.4 0 1.3 1.5 3.3 1.5 5.3 0M12 13V9m0-5c1 1 1 2.3 0 3-1-.7-1-2 0-3Z"/></>,
  chart: <><path d="M4 20V4M4 20h16"/><path d="M8 16v-5m4 5V8m4 8v-3"/></>,
  shield: <><path d="M12 3 5 6v6c0 4 3 7.5 7 9 4-1.5 7-5 7-9V6Z"/><path d="m9 12 2 2 4-4"/></>,
  menu: <path d="M4 6h16M4 12h16M4 18h16"/>,
  logout: <><path d="M9 4H4v16h5m5-4 4-4-4-4m-5 4h12"/></>,
  store: <><path d="M4 9h16l-1.5-5h-13ZM5 9v11h14V9"/><path d="M10 20v-5h4v5"/></>,
  tag: <><path d="M3 12V4h8l10 10-8 8Z"/><circle cx="7.5" cy="8.5" r="1.5"/></>,
};

function Icon({ name, ...props }) {
  return <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" {...props}>{paths[name]}</svg>;
}

function Brand() {
  return <a className="brand" href="/painel"><span className="brand-icon"><Icon name="bread" width="26" height="26"/></span><span>Padaria<span className="brand-caption">Ponto de venda</span></span></a>;
}

function Sidebar({ user, open, busy }) {
  const links = [['/painel', 'home', 'Painel'], ['/caixa', 'register', 'Caixa (PDV)'], ['/produtos', 'products', 'Produtos'], ['/encomendas', 'cake', 'Encomendas'], ['/pedidos', 'orders', 'Pedidos iFood']];
  const grupos = [
    ['Operação', links],
    ...(user.role === 'admin' ? [['Gestão', [['/relatorios', 'chart', 'Relatórios'], ['/promocoes', 'tag', 'Promoções'], ['/lojas', 'store', 'Lojas'], ['/usuarios', 'users', 'Usuários'], ['/auditoria', 'shield', 'Auditoria']]]] : []),
  ];
  return <aside className={`sidebar ${open ? 'is-open' : ''}`} id="navigation">
    <Brand/>
    <nav aria-label="Menu principal">{grupos.map(([grupo, itens]) => <section key={grupo} aria-label={grupo}>
      <p className="nav-label">{grupo}</p>
      {itens.map(([href, icon, label]) => {
        const active = location.pathname === href || location.pathname.startsWith(`${href}/`);
        return <a key={href} href={href} className={`nav-link ${active ? 'active' : ''}`} aria-current={active ? 'page' : undefined}><Icon name={icon}/>{label}</a>;
      })}
    </section>)}</nav>
    <div className="user-profile"><span className="avatar">{user.name.slice(0, 1).toUpperCase()}</span><a className="profile-link" href="/conta" title="Minha conta"><strong>{user.name}</strong><small>{user.role === 'admin' ? 'Administrador' : 'Atendente'} · minha conta</small></a><form method="post" action="/logout"><button className="icon-button" type="submit" aria-label="Sair da conta" title="Sair da conta" disabled={busy}><Icon name="logout"/></button></form></div>
  </aside>;
}

function App() {
  const [page, setPage] = useState(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [open, setOpen] = useState(false);
  const [version, setVersion] = useState(0);
  const requestId = useRef(0);
  const inFlight = useRef(false);

  const load = useCallback(async (url, init = {}, historyMode = 'push') => {
    const id = ++requestId.current;
    inFlight.current = true;
    setBusy(true);
    setError('');
    try {
      const result = await requestPage(url, init);
      if (id !== requestId.current) return;
      const destination = new URL(result.url);
      const path = destination.pathname + destination.search;
      if (init.method !== 'POST' || result.status < 400) {
        if (historyMode === 'push' && path !== location.pathname + location.search) history.pushState(null, '', path);
        else if (historyMode === 'replace' || path !== location.pathname + location.search) history.replaceState(null, '', path);
      }
      setPage(result.page);
      setVersion(value => value + 1);
      setOpen(false);
      document.title = `${titleOf(result.page)} · Padaria`;
      window.scrollTo(0, 0);
    } catch (err) {
      if (id === requestId.current) setError(err.message);
    } finally {
      if (id === requestId.current) {
        inFlight.current = false;
        setBusy(false);
      }
    }
  }, []);

  useEffect(() => {
    load(location.href, {}, 'replace');
    const back = () => load(location.href, {}, 'replace');
    window.addEventListener('popstate', back);
    return () => window.removeEventListener('popstate', back);
  }, [load]);

  useEffect(() => {
    if (version) document.getElementById('page-content')?.focus({ preventScroll: true });
  }, [version]);

  useEffect(() => {
    if (!open) return;
    const dismiss = event => {
      if (event.key === 'Escape') setOpen(false);
    };
    window.addEventListener('keydown', dismiss);
    return () => window.removeEventListener('keydown', dismiss);
  }, [open]);

  useEffect(() => {
    const every = { pedidos: 5000, painel: 30000 }[page?.pagina];
    if (!every) return;
    const current = page.pagina;
    const timer = window.setInterval(async () => {
      if (inFlight.current || document.hidden) return;
      const id = requestId.current;
      try {
        const result = await requestPage(location.href);
        if (id === requestId.current && !inFlight.current) {
          if (result.page.pagina === current) setPage(result.page);
          else load(location.href, {}, 'replace');
        }
      } catch (err) {
        if (id === requestId.current) setError(err.message);
      }
    }, every);
    return () => window.clearInterval(timer);
  }, [page?.pagina, load]);

  function navigate(event) {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    const link = event.target.closest('a');
    if (!link || link.target || link.hasAttribute('download')) return;
    const url = new URL(link.href);
    if (url.origin !== location.origin || url.hash) return;
    event.preventDefault();
    if (!inFlight.current) load(url.href);
  }

  function submit(event) {
    event.preventDefault();
    if (inFlight.current) return;
    const form = event.target;
    if (form.dataset.confirm && !window.confirm(form.dataset.confirm)) return;
    const url = new URL(form.action);
    const fields = new URLSearchParams(new FormData(form));
    if (form.method.toLowerCase() === 'get') {
      url.search = fields.toString();
      load(url.href);
    } else {
      load(url.href, { method: 'POST', body: fields });
    }
  }

  const notice = error && <p role="alert" className="alerta">{error} <button type="button" className="btn sec" onClick={() => load(location.href, {}, 'replace')}>Recarregar</button></p>;
  const content = <main id="page-content" tabIndex={-1} aria-busy={busy}>{notice}{page ? <fieldset className="page-fields" disabled={busy} key={version}><Page page={page}/></fieldset> : <p role="status">Carregando painel…</p>}</main>;
  const user = page?.usuario && { name: page.usuario.nome, role: page.usuario.papel, place: page.usuario.terminal ? `${page.usuario.loja} · ${page.usuario.terminal}` : page.usuario.loja_atual };

  if (!user) return <div className="login-layout" onClick={navigate} onSubmit={submit}>
    <section className="login-story"><Brand/><div className="login-context"><h1>Painel da padaria</h1><p>Caixa, estoque e encomendas.</p></div></section>
    <section className="login-panel"><div className="login-card">{content}</div></section>
  </div>;

  return <div className="app-layout" onClick={navigate} onSubmit={submit}>
    <a className="skip-link" href="#page-content">Pular para o conteúdo</a>
    {open && <button type="button" className="nav-backdrop" aria-label="Fechar menu lateral" onClick={() => setOpen(false)}/>}
    <Sidebar user={user} open={open} busy={busy}/>
    <div className="workspace">
      <header className="topbar"><div className="breadcrumb"><button type="button" className="icon-button menu-toggle" aria-label={open ? 'Fechar menu' : 'Abrir menu'} aria-expanded={open} aria-controls="navigation" onClick={() => setOpen(!open)}><Icon name="menu"/></button><strong>{titleOf(page)}</strong></div>{user.place && <span className="workspace-label"><Icon name="store" width="16" height="16"/>{user.place}</span>}</header>
      <div className="page-wrap">{content}</div>
    </div>
  </div>;
}

createRoot(document.getElementById('app')).render(<App/>);
