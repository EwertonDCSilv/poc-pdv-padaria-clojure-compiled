import React from 'react';

const money = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
const dateTime = new Intl.DateTimeFormat('pt-BR', { timeZone: 'America/Sao_Paulo', dateStyle: 'short', timeStyle: 'short' });
const time = new Intl.DateTimeFormat('pt-BR', { timeZone: 'America/Sao_Paulo', timeStyle: 'short' });

export const moeda = value => money.format(Number(value || 0));
export const dataHora = iso => (iso ? dateTime.format(new Date(iso)) : '');
export const hora = iso => (iso ? time.format(new Date(iso)) : '');
export const admin = user => user?.papel === 'admin';

export { centavos } from './dinheiro.js';

export function Heading({ title, children }) {
  return <><h2>{title}</h2>{children && <p className="page-description">{children}</p>}</>;
}

export function Field({ name, label, fields = {}, errors = {}, options, hint, ...props }) {
  const invalid = Boolean(errors[name]);
  const common = { id: name, name, defaultValue: fields[name] ?? '', 'aria-invalid': invalid, 'aria-describedby': invalid ? `${name}-error` : undefined, ...props };
  return <><label htmlFor={name}>{label}</label>{options ? <select {...common}>{options.map(option => Array.isArray(option) ? <option key={option[0]} value={option[0]}>{option[1]}</option> : <option key={option} value={option}>{option || 'Selecione…'}</option>)}</select> : <input {...common}/>}{hint && <small className="hint">{hint}</small>}{invalid && <div className="erro" id={`${name}-error`}>{errors[name]}</div>}</>;
}

export function Remove({ action, label = 'Excluir', question, children }) {
  return <form method="post" action={action} data-confirm={question} className="acoes">{children}<button className="btn perigo" type="submit">{label}</button></form>;
}

export function Status({ status }) {
  return <span className={`tag ${status}`}>{String(status).replace('_', ' ')}</span>;
}

export function Stats({ items }) {
  return <section className="stats">{items.map(([label, value, hint]) => <div className="stat" key={label}><span className="stat-label">{label}</span><strong>{value}</strong><small>{hint}</small></div>)}</section>;
}

export function Panel({ title, description, action, children, className = '' }) {
  return <section className={`panel ${className}`}><div className="panel-heading"><div><h3>{title}</h3>{description && <p>{description}</p>}</div>{action}</div>{children}</section>;
}

export function Table({ head, rows, empty = 'Nada por aqui.', numeric = [] }) {
  if (!rows.length) return <p className="empty-state">{empty}</p>;
  return <div className="table-scroll"><table><thead><tr>{head.map((h, i) => <th key={h} className={numeric.includes(i) ? 'num' : undefined}>{h}</th>)}</tr></thead><tbody>{rows.map((cells, r) => <tr key={r}>{cells.map((c, i) => <td key={i} className={numeric.includes(i) ? 'num' : undefined}>{c}</td>)}</tr>)}</tbody></table></div>;
}

/** Vertical bars (one or two stacked series) with a hover/focus tooltip per bar and a table view. */
export function Bars({ data, series, label, format = moeda, caption }) {
  const totals = data.map(d => series.reduce((s, [key]) => s + Number(d[key] || 0), 0));
  const max = Math.max(...totals, 0) || 1;
  return <figure className="chart">
    {caption && <figcaption>{caption}</figcaption>}
    {series.length > 1 && <ul className="legend">{series.map(([key, name, color]) => <li key={key}><span className="swatch" style={{ background: color }}/>{name}</li>)}</ul>}
    <div className="bars" role="list">{data.map((d, i) => <div className="bar-slot" role="listitem" key={label(d)} tabIndex={0} aria-label={`${label(d)}: ${series.map(([key, name]) => `${name} ${format(d[key])}`).join(', ')}`}>
      <div className="bar-stack" style={{ height: `${(totals[i] / max) * 100}%` }}>{series.slice().reverse().map(([key, , color]) => Number(d[key]) > 0 && <span key={key} className="bar-seg" style={{ flexGrow: Number(d[key]), background: color }}/>)}</div>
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
