import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { createRoot } from 'react-dom/client';
import './app.css';
import { api, onUnauthenticated, setCsrfToken } from './api.js';
import { Link, loginPath, match, navigate, notify, safeNext, useLocation } from './router.js';
import { Forbidden, NotFound, SessionContext, TitleContext } from './ui.jsx';
import { Login, Order, Orders, Product, ProductEdit, ProductNew, Products, UserNew, Users } from './pages.jsx';
import { Register, RegisterClosing, RegisterSummary, RegisterTerminal, Sale } from './register.jsx';
import { Account, Audit, Dashboard, Reports } from './management.jsx';
import { Preorder, PreorderNew, Preorders } from './preorders.jsx';
import { Promotions } from './promotions.jsx';
import { Stores } from './stores.jsx';

// Telas do painel: [padrão, componente, só admin]. Literais antes de capturas.
const ROUTES = [
  ['/dashboard', Dashboard], ['/account', Account],
  ['/register', Register], ['/register/terminal', RegisterTerminal], ['/register/closing', RegisterClosing],
  ['/registers/:id', RegisterSummary], ['/sales/:id', Sale],
  ['/products', Products], ['/products/new', ProductNew], ['/products/:id', Product], ['/products/:id/edit', ProductEdit],
  ['/orders', Orders], ['/orders/:id', Order],
  ['/preorders', Preorders], ['/preorders/new', PreorderNew], ['/preorders/:id', Preorder],
  ['/reports', Reports, true], ['/audit', Audit, true], ['/stores', Stores, true], ['/promotions', Promotions, true],
  ['/users', Users, true], ['/users/new', UserNew, true],
];

function resolve(pathname) {
  for (const [pattern, component, adminOnly] of ROUTES) {
    const params = match(pattern, pathname);
    if (params) return { component, params, adminOnly: Boolean(adminOnly) };
  }
  return { component: NotFound, params: {}, adminOnly: false };
}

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
  return <Link className="brand" to="/dashboard"><span className="brand-icon"><Icon name="bread" width="26" height="26"/></span><span>Padaria<span className="brand-caption">Ponto de venda</span></span></Link>;
}

function Sidebar({ user, open, pathname, onLogout }) {
  const links = [['/dashboard', 'home', 'Painel'], ['/register', 'register', 'Caixa (PDV)'], ['/products', 'products', 'Produtos'], ['/preorders', 'cake', 'Encomendas'], ['/orders', 'orders', 'Pedidos iFood']];
  const groups = [
    ['Operação', links],
    ...(user.role === 'admin' ? [['Gestão', [['/reports', 'chart', 'Relatórios'], ['/promotions', 'tag', 'Promoções'], ['/stores', 'store', 'Lojas'], ['/users', 'users', 'Usuários'], ['/audit', 'shield', 'Auditoria']]]] : []),
  ];
  return <aside className={`sidebar ${open ? 'is-open' : ''}`} id="navigation">
    <Brand/>
    <nav aria-label="Menu principal">{groups.map(([group, items]) => <section key={group} aria-label={group}>
      <p className="nav-label">{group}</p>
      {items.map(([href, icon, label]) => {
        const active = pathname === href || pathname.startsWith(`${href}/`) || (href === '/register' && /^\/(registers|sales)\//.test(pathname));
        return <Link key={href} to={href} className={`nav-link ${active ? 'active' : ''}`} aria-current={active ? 'page' : undefined}><Icon name={icon}/>{label}</Link>;
      })}
    </section>)}</nav>
    <div className="user-profile"><span className="avatar">{user.name.slice(0, 1).toUpperCase()}</span><Link className="profile-link" to="/account" title="Minha conta"><strong>{user.name}</strong><small>{user.role === 'admin' ? 'Administrador' : 'Atendente'} · minha conta</small></Link><button className="icon-button" type="button" aria-label="Sair da conta" title="Sair da conta" onClick={onLogout}><Icon name="logout"/></button></div>
  </aside>;
}

function Flash({ flash }) {
  if (!flash) return null;
  return <p role={flash.kind === 'alert' ? 'alert' : 'status'} className={flash.kind === 'alert' ? 'alert' : 'flash'}>{flash.text} <button type="button" className="flash-close" aria-label="Fechar aviso" onClick={() => notify(null)}>×</button></p>;
}

function App() {
  const location = useLocation();
  const [session, setSession] = useState(undefined); // undefined: carregando; null: sem sessão
  const [options, setOptions] = useState(null);
  const [fatal, setFatal] = useState(null);
  const [open, setOpen] = useState(false);
  const [title, setTitle] = useState('');
  const user = session?.user ?? null;

  useEffect(() => {
    onUnauthenticated(() => setSession(null));
    api('/session')
      .then(r => { setCsrfToken(r.data.csrf_token); setSession(r.data); })
      .catch(err => (err.status === 401 ? setSession(null) : setFatal(err)));
  }, []);

  useEffect(() => {
    if (!user) return;
    api('/options').then(r => setOptions(r.data)).catch(err => { if (err.status !== 401) setFatal(err); });
  }, [user?.id]);

  // Sem sessão, qualquer tela leva ao login (com o destino legível); com
  // sessão, o login e a raiz levam ao painel.
  useEffect(() => {
    if (session === undefined) return;
    const { pathname, search } = location;
    if (!session && pathname !== '/login') navigate(loginPath(pathname, search), { replace: true });
    else if (session && pathname === '/login') navigate(safeNext(new URLSearchParams(search).get('next')), { replace: true });
    else if (session && pathname === '/') navigate('/dashboard', { replace: true });
  }, [session, location]);

  useEffect(() => { setOpen(false); }, [location.key]);
  useEffect(() => { if (title) document.title = `${title} · Padaria`; }, [title]);
  useEffect(() => {
    if (!open) return undefined;
    const dismiss = event => { if (event.key === 'Escape') setOpen(false); };
    window.addEventListener('keydown', dismiss);
    return () => window.removeEventListener('keydown', dismiss);
  }, [open]);

  const logout = useCallback(async () => {
    try { await api('/session', { method: 'DELETE' }); } catch { /* a sessão some do mesmo jeito */ }
    setCsrfToken(null);
    setSession(null);
    navigate('/login', { replace: true, flash: { text: 'Você saiu da conta.', kind: 'ok' } });
  }, []);

  const context = useMemo(() => ({ user, options: options ?? {}, setSession }), [user, options]);

  if (fatal) return <main className="page-wrap"><p role="alert" className="alert">{fatal.message} <button type="button" className="btn sec" onClick={() => window.location.reload()}>Recarregar</button></p></main>;
  if (session === undefined) return <main className="page-wrap"><p role="status" className="empty-state">Carregando painel…</p></main>;

  if (!user) {
    return <SessionContext.Provider value={context}><TitleContext.Provider value={setTitle}><div className="login-layout">
      <section className="login-story"><Brand/><div className="login-context"><h1>Painel da padaria</h1><p>Caixa, estoque e encomendas.</p></div></section>
      <section className="login-panel"><div className="login-card"><main id="page-content" tabIndex={-1}><Flash flash={location.flash}/>{location.pathname === '/login' && <Login key={location.key}/>}</main></div></section>
    </div></TitleContext.Provider></SessionContext.Provider>;
  }

  if (!options) return <main className="page-wrap"><p role="status" className="empty-state">Carregando painel…</p></main>;

  const route = resolve(location.pathname);
  const Page = route.adminOnly && user.role !== 'admin' ? Forbidden : route.component;
  const place = user.terminal ? `${user.store} · ${user.terminal}` : user.current_store;

  return <SessionContext.Provider value={context}><TitleContext.Provider value={setTitle}><div className="app-layout">
    <a className="skip-link" href="#page-content">Pular para o conteúdo</a>
    {open && <button type="button" className="nav-backdrop" aria-label="Fechar menu lateral" onClick={() => setOpen(false)}/>}
    <Sidebar user={user} open={open} pathname={location.pathname} onLogout={logout}/>
    <div className="workspace">
      <header className="topbar"><div className="breadcrumb"><button type="button" className="icon-button menu-toggle" aria-label={open ? 'Fechar menu' : 'Abrir menu'} aria-expanded={open} aria-controls="navigation" onClick={() => setOpen(!open)}><Icon name="menu"/></button><strong>{title}</strong></div>{place && <span className="workspace-label"><Icon name="store" width="16" height="16"/>{place}</span>}</header>
      <div className="page-wrap"><main id="page-content" tabIndex={-1}><Flash flash={location.flash}/><Page key={location.key} params={route.params}/></main></div>
    </div>
  </div></TitleContext.Provider></SessionContext.Provider>;
}

createRoot(document.getElementById('app')).render(<App/>);
