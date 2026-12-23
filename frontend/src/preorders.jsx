import React from 'react';
import { dateTimeLabel, Field, Heading, currency, Panel, Status } from './ui.jsx';

const LABELS = { SCHEDULED: 'Agendadas', IN_PRODUCTION: 'Em produção', READY: 'Prontas', DELIVERED: 'Entregues', CANCELLED: 'Canceladas' };

const actions = { produce: 'Iniciar produção', ready: 'Marcar pronta', deliver: 'Entregar ao cliente', cancel: 'Cancelar' };
const hourOf = local => String(local).slice(11, 16);

function Card({ e, late }) {
  return <li className={`preorder-card ${late ? 'late' : ''}`}>
    <span className="preorder-hour">{hourOf(e.local_pickup)}</span>
    <span className="preorder-info"><a href={`/preorders/${e.id}`}>{e.customer}</a><small>{e.description}</small></span>
    <span className="preorder-value">{currency(e.value)}<small>{Number(e.balance) > 0 ? `falta ${currency(e.balance)}` : 'paid'}</small></span>
    <Status status={e.status}/></li>;
}

export function Preorders({ data: d }) {
  const counts = Object.fromEntries(d.count.map(c => [c.status, c.n]));
  const late = new Set(d.late.map(e => e.id));
  return <><Heading title="Encomendas">Bolos, tortas e salgados com dia e hora para retirar.</Heading>
    <div className="toolbar-plain"><div className="actions"><a className={`btn ${d.status ? 'sec' : ''}`} href="/preorders">Agenda</a>{d.valid_statuses.map(s => <a key={s} className={`btn ${d.status === s ? '' : 'sec'}`} href={`/preorders?status=${s}`}>{LABELS[s] || s} ({counts[s] || 0})</a>)}<a className="btn" href="/preorders/new">+ Nova encomenda</a></div></div>
    {!d.status && late.size > 0 && <p className="alert" role="status">{late.size} encomenda(s) passaram do horário de retirada e ainda não foram entregues.</p>}
    {d.status
      ? <Panel title={LABELS[d.status] || d.status}>{d.listing.length ? <ul className="preorder-list">{d.listing.map(e => <Card key={e.id} e={e}/>)}</ul> : <p className="empty-state">Nenhuma encomenda neste status.</p>}</Panel>
      : d.agenda.length
        ? d.agenda.map(day => <Panel key={day.day} title={day.label} description={`${day.day.split('-').reverse().join('/')} · ${day.preorders.length} encomenda(s) · ${currency(day.total)}`}><ul className="preorder-list">{day.preorders.map(e => <Card key={e.id} e={e} late={late.has(e.id)}/>)}</ul></Panel>)
        : <p className="empty-state">Nenhuma encomenda em aberto. Que tal registrar a próxima?</p>}</>;
}

export function PreorderForm({ data: d }) {
  const f = d.fields, e = d.errors;
  return <><Heading title="Nova encomenda">Registre o pedido, o sinal e quando o cliente vem buscar. Com e-mail, o cliente recebe a confirmação, o lembrete da véspera e o aviso de pronta.</Heading>
    <form className="form-card" method="post" action="/preorders">
      <Field name="customer" label="Cliente" fields={f} errors={e} maxLength={120} required/>
      <div className="form-row"><div><Field name="phone" label="Telefone" fields={f} errors={e} inputMode="tel" required placeholder="(11) 99999-0000"/></div><div><Field name="email" label="E-mail (opcional)" type="email" fields={f} errors={e}/></div></div>
      <Field name="description" label="O que vai ser feito" fields={f} errors={e} maxLength={500} required placeholder="Bolo de chocolate 2 kg, escrito “Parabéns, Ana”"/>
      <div className="form-row"><div><Field name="value" label="Valor total (R$)" fields={f} errors={e} inputMode="decimal" required/></div><div><Field name="deposit" label="Sinal pago (R$)" fields={f} errors={e} inputMode="decimal" placeholder="0,00"/></div></div>
      <div className="form-row"><div><Field name="date" label="Data de retirada" type="date" fields={f} errors={e} required/></div><div><Field name="hour" label="Hora" type="time" fields={f} required/></div></div>
      <Field name="note" label="Observação" fields={f} maxLength={300}/>
      <p className="actions"><button className="btn" type="submit">Salvar encomenda</button><a className="btn sec" href="/preorders">Cancelar</a></p>
    </form></>;
}

export function Preorder({ data: { preorder: e } }) {
  return <><h2>Encomenda #{e.id} <Status status={e.status}/></h2>
    <p className="page-description">Registrada em {dateTimeLabel(e.created_at)} por {e.created_by || '—'}</p>
    <div className="two-columns">
      <div className="detail-card"><p><strong>Cliente:</strong> {e.customer}<br/><strong>Telefone:</strong> {e.phone}{e.email && <><br/><strong>E-mail:</strong> {e.email}</>}</p>
        <p><strong>Pedido:</strong> {e.description}{e.note && <><br/><strong>Observação:</strong> {e.note}</>}</p>
        <p><strong>Retirada:</strong> {e.pickup_text}</p></div>
      <div className="detail-card amounts"><dl className="totals"><dt>Valor</dt><dd>{currency(e.value)}</dd><dt>Sinal</dt><dd>{currency(e.deposit)}</dd><dt className="total">A receber</dt><dd className="total">{currency(e.balance)}</dd></dl></div>
    </div>
    <div className="actions"><a className="btn sec" href="/preorders">Voltar</a>{e.actions.map(a => <form key={a} method="post" action={`/preorders/${e.id}/status`} data-confirm={a === 'cancel' ? 'Cancelar esta encomenda?' : undefined}><input type="hidden" name="action" value={a}/><input type="hidden" name="from" value={e.status}/><button type="submit" className={`btn ${a === 'cancel' ? 'danger' : ''}`}>{actions[a]}</button></form>)}</div></>;
}
