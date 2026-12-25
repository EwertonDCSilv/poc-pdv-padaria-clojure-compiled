import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { api } from './api.js';
import { Link, navigate, notify } from './router.js';
import { statusLabel } from './labels.js';

const money = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
const dateTime = new Intl.DateTimeFormat('pt-BR', { timeZone: 'America/Sao_Paulo', dateStyle: 'short', timeStyle: 'short' });
const time = new Intl.DateTimeFormat('pt-BR', { timeZone: 'America/Sao_Paulo', timeStyle: 'short' });

export const currency = value => money.format(Number(value || 0));
export const dateTimeLabel = iso => (iso ? dateTime.format(new Date(iso)) : '');
export const hour = iso => (iso ? time.format(new Date(iso)) : '');
export const admin = user => user?.role === 'admin';
/** "4.50" -> "4,50" para preencher um campo de valor. */
export const decimalField = value => (value === null || value === undefined ? '' : String(value).replace('.', ','));

export { cents } from './money.js';
export { statusLabel };

// ------------------------------------------------------------ sessão e título

export const SessionContext = createContext({ user: null, options: {}, setSession: () => {} });
export const useSession = () => useContext(SessionContext);

export const TitleContext = createContext(() => {});
/** Título da página na barra superior e na aba do navegador. */
export function useTitle(title) {
  const set = useContext(TitleContext);
  useEffect(() => { if (title) set(title); }, [title, set]);
}

// ------------------------------------------------------------ dados

/**
 * GET de `path` na API: {data, error, loading, reload}. `poll` (ms) recarrega
 * em segundo plano enquanto a aba está visível; os dados anteriores ficam na
 * tela até chegar a resposta nova.
 */
export function useResource(path, { poll } = {}) {
  const [state, setState] = useState({ data: null, error: null, loading: true });
  const [tick, setTick] = useState(0);
  useEffect(() => {
    if (!path) return undefined;
    const control = new AbortController();
    api(path, { signal: control.signal })
      .then(r => setState({ data: r.data, error: null, loading: false }))
      .catch(err => { if (err.name !== 'AbortError') setState(s => ({ ...s, error: err, loading: false })); });
    return () => control.abort();
  }, [path, tick]);
  useEffect(() => {
    if (!poll) return undefined;
    const timer = setInterval(() => { if (!document.hidden) setTick(t => t + 1); }, poll);
    return () => clearInterval(timer);
  }, [poll]);
  const reload = useCallback(() => setTick(t => t + 1), []);
  return { ...state, reload };
}

/** Mostra carregando, erro ou `children(data)`. */
export function Loaded({ resource, children }) {
  const { data, error } = resource;
  if (error && !data) {
    if (error.status === 404) return <NotFound/>;
    if (error.status === 403) return <Forbidden/>;
    return <p role="alert" className="alert">{error.message} <button type="button" className="btn sec" onClick={resource.reload}>Tentar de novo</button></p>;
  }
  if (!data) return <p role="status" className="empty-state">Carregando…</p>;
  return children(data);
}

export function NotFound() {
  useTitle('Não encontrado');
  return <><Heading title="Não encontrado"/><p>A página que você procurou não foi encontrada.</p><Link className="btn sec" to="/dashboard">Voltar para o painel</Link></>;
}

export function Forbidden() {
  useTitle('Acesso negado');
  return <><Heading title="Acesso negado"/><p>Esta ação exige o papel de administrador.</p><Link className="btn sec" to="/dashboard">Voltar para o painel</Link></>;
}

// ------------------------------------------------------------ formulários

const ErrorsContext = createContext({});

/**
 * Formulário que fala JSON com a API. Os campos viram um objeto de strings
 * (FormData); `body` pode transformá-lo. 422 marca os campos com o erro; um
 * erro sem campo correspondente, ou outro status, vira aviso na página.
 * `onSuccess(data)` decide o que fazer depois (navegar, recarregar...).
 */
export function Form({ action, method = 'POST', body, confirm, onSuccess, children, ...props }) {
  const [errors, setErrors] = useState({});
  const busy = useRef(false);
  const [pending, setPending] = useState(false);
  async function submit(event) {
    event.preventDefault();
    if (busy.current) return;
    if (confirm && !window.confirm(confirm)) return;
    const form = event.currentTarget;
    const fields = Object.fromEntries(new FormData(form));
    busy.current = true;
    setPending(true);
    try {
      const r = await api(typeof action === 'function' ? action(fields) : action, { method, body: body ? body(fields) : fields });
      setErrors({});
      await onSuccess?.(r.data, form);
    } catch (err) {
      if (err.status === 422) {
        setErrors(err.errors);
        const loose = Object.entries(err.errors).filter(([name]) => !form.elements.namedItem(name));
        notify(loose.length ? loose.map(([, msg]) => msg).join(' ') : 'Confira os campos destacados.', 'alert');
      } else if (err.code !== 'unauthenticated') {
        // Sessão expirada: o App já leva ao login. Senha errada (401
        // invalid-credentials) e os demais erros viram aviso.
        notify(err.message, 'alert');
      }
    } finally {
      busy.current = false;
      setPending(false);
    }
  }
  return <ErrorsContext.Provider value={errors}><form onSubmit={submit} aria-busy={pending} data-pending={pending || undefined} {...props}>{children}</form></ErrorsContext.Provider>;
}

/** Botão que dispara uma ação na API (POST/PUT/DELETE) sem campos visíveis. */
export function Action({ action, method = 'POST', body, confirm, onSuccess, className = 'btn', label, children }) {
  return <Form action={action} method={method} body={() => body} confirm={confirm} onSuccess={onSuccess} className="inline-form">{children}<button className={className} type="submit">{label}</button></Form>;
}

export function Field({ name, label, fields = {}, errors, options, hint, ...props }) {
  const contextErrors = useContext(ErrorsContext);
  const message = (errors ?? contextErrors)[name];
  const invalid = Boolean(message);
  const common = { id: name, name, defaultValue: fields[name] ?? '', 'aria-invalid': invalid, 'aria-describedby': invalid ? `${name}-error` : undefined, ...props };
  return <><label htmlFor={name}>{label}</label>{options ? <select {...common}>{options.map(option => Array.isArray(option) ? <option key={option[0]} value={option[0]}>{option[1]}</option> : <option key={option} value={option}>{option || 'Selecione…'}</option>)}</select> : <input {...common}/>}{hint && <small className="hint">{hint}</small>}{invalid && <div className="error" id={`${name}-error`}>{message}</div>}</>;
}

/** Erro de um campo controlado fora de <Field>. */
export function FieldError({ name }) {
  const message = useContext(ErrorsContext)[name];
  return message ? <div className="error" id={`${name}-error`}>{message}</div> : null;
}

/** Exclui um recurso (DELETE) com confirmação. */
export function Remove({ action, label = 'Excluir', question, onSuccess }) {
  return <Action action={action} method="DELETE" confirm={question} className="btn danger" label={label} onSuccess={onSuccess}/>;
}

/** Envia um formulário GET como navegação (filtros e buscas). */
export function SearchForm({ to, children, className = 'actions' }) {
  function submit(event) {
    event.preventDefault();
    const q = new URLSearchParams();
    for (const [k, v] of new FormData(event.currentTarget)) if (String(v).trim()) q.set(k, String(v).trim());
    const text = q.toString();
    navigate(text ? `${to}?${text}` : to);
  }
  return <form className={className} onSubmit={submit}>{children}</form>;
}

// ------------------------------------------------------------ apresentação

export function Heading({ title, children }) {
  useTitle(title);
  return <><h2>{title}</h2>{children && <p className="page-description">{children}</p>}</>;
}

export function Status({ status, order = false }) {
  return <span className={`tag ${status}`}>{statusLabel(status, order)}</span>;
}

export function Stats({ items }) {
  return <section className="stats">{items.map(([label, value, hint]) => <div className="stat" key={label}><span className="stat-label">{label}</span><strong>{value}</strong><small>{hint}</small></div>)}</section>;
}

export function Panel({ title, description, action, children, className = '' }) {
  return <section className={`panel ${className}`}><div className="panel-heading"><div><h3>{title}</h3>{description && <p>{description}</p>}</div>{action}</div>{children}</section>;
}

export function Table({ head, rows, empty = 'Nada por aqui.', numeric = [] }) {
  if (!rows.length) return <p className="empty-state">{empty}</p>;
  return <div className="table-scroll"><table><thead><tr>{head.map((h, i) => <th key={h || i} className={numeric.includes(i) ? 'num' : undefined}>{h}</th>)}</tr></thead><tbody>{rows.map((cells, r) => <tr key={r}>{cells.map((c, i) => <td key={i} className={numeric.includes(i) ? 'num' : undefined}>{c}</td>)}</tr>)}</tbody></table></div>;
}

/** Vertical bars (one or two stacked series) with a hover/focus tooltip per bar and a table view. */
export function Bars({ data, series, label, format = currency, caption }) {
  const totals = data.map(d => series.reduce((s, [key]) => s + Number(d[key] || 0), 0));
  const max = Math.max(...totals, 0) || 1;
  return <figure className="chart">
    {caption && <figcaption>{caption}</figcaption>}
    {series.length > 1 && <ul className="legend">{series.map(([key, name, color]) => <li key={key}><span className="swatch" style={{ background: color }}/>{name}</li>)}</ul>}
    <div className="bars" role="list">{data.map((d, i) => <div className="bar-slot" role="listitem" key={label(d)} tabIndex={0} aria-label={`${label(d)}: ${series.map(([key, name]) => `${name} ${format(d[key])}`).join(', ')}`}>
      <div className="bar-stack" style={{ height: `${(totals[i] / max) * 100}%` }}>{series.slice().reverse().map(([key, , color]) => Number(d[key]) > 0 && <span key={key} className="bar-sec" style={{ flexGrow: Number(d[key]), background: color }}/>)}</div>
      <span className="bar-label">{label(d)}</span>
      <span className="tip" role="presentation"><strong>{label(d)}</strong>{series.map(([key, name]) => <span key={key}>{name}: {format(d[key])}</span>)}</span>
    </div>)}</div>
    <details className="chart-table"><summary>Ver tabela</summary><Table head={['', ...series.map(s => s[1])]} rows={data.map(d => [label(d), ...series.map(([key]) => format(d[key]))])} numeric={series.map((_, i) => i + 1)}/></details>
  </figure>;
}

/** Horizontal share bars: one row per category, single hue, value and % labelled. */
export function Shares({ rows }) {
  const max = Math.max(...rows.map(r => Number(r.value)), 0) || 1;
  return <ul className="shares">{rows.map(r => <li key={r.label}><span className="share-label">{r.label}</span><span className="share-track"><span className="share-bar" style={{ width: `${(Number(r.value) / max) * 100}%` }}/></span><span className="share-value">{r.text}</span></li>)}</ul>;
}
