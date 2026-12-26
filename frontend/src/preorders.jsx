import React from 'react';
import { Link, navigate, notify, queryString, useLocation } from './router.js';
import { addDays, dateBr, dayLabel, localDateTime, PREORDER_ACTIONS, PREORDER_GROUPS, todayIso } from './labels.js';
import { Action, currency, dateTimeLabel, Field, Form, Heading, Loaded, Panel, Status, useResource, useTitle } from './ui.jsx';

const hourOf = local => String(local).slice(11, 16);

function Card({ e, late }) {
  return <li className={`preorder-card ${late ? 'late' : ''}`}>
    <span className="preorder-hour">{hourOf(e.local_pickup)}</span>
    <span className="preorder-info"><Link to={`/preorders/${e.id}`}>{e.customer}</Link><small>{e.description}</small></span>
    <span className="preorder-value">{currency(e.value)}<small>{Number(e.balance) > 0 ? `falta ${currency(e.balance)}` : 'pago'}</small></span>
    <Status status={e.status}/></li>;
}

export function Preorders() {
  const { search } = useLocation();
  const status = new URLSearchParams(search).get('status') ?? '';
  const res = useResource(`/preorders${queryString({ status })}`);
  return <Loaded resource={res}>{d => {
    const late = new Set(d.late);
    return <><Heading title="Encomendas">Bolos, tortas e salgados com dia e hora para retirar.</Heading>
      <div className="toolbar-plain"><div className="actions"><Link className={`btn ${d.status ? 'sec' : ''}`} to="/preorders">Agenda</Link>{d.statuses.map(s => <Link key={s} className={`btn ${d.status === s ? '' : 'sec'}`} to={`/preorders?status=${s}`}>{PREORDER_GROUPS[s] || s} ({d.counts[s] || 0})</Link>)}<Link className="btn" to="/preorders/new">+ Nova encomenda</Link></div></div>
      {!d.status && late.size > 0 && <p className="alert" role="status">{late.size} encomenda(s) passaram do horário de retirada e ainda não foram entregues.</p>}
      {d.status
        ? <Panel title={PREORDER_GROUPS[d.status] || d.status}>{d.listing.length ? <ul className="preorder-list">{d.listing.map(e => <Card key={e.id} e={e}/>)}</ul> : <p className="empty-state">Nenhuma encomenda neste status.</p>}</Panel>
        : d.agenda.length
          ? d.agenda.map(day => <Panel key={day.day} title={dayLabel(day.day, d.today)} description={`${dateBr(day.day)} · ${day.preorders.length} encomenda(s) · ${currency(day.total)}`}><ul className="preorder-list">{day.preorders.map(e => <Card key={e.id} e={e} late={late.has(e.id)}/>)}</ul></Panel>)
          : <p className="empty-state">Nenhuma encomenda em aberto. Que tal registrar a próxima?</p>}</>;
  }}</Loaded>;
}

export function PreorderNew() {
  const fields = { date: addDays(todayIso(), 1), hour: '10:00' };
  return <><Heading title="Nova encomenda">Registre o pedido, o sinal e quando o cliente vem buscar. Com e-mail, o cliente recebe a confirmação, o lembrete da véspera e o aviso de pronta.</Heading>
    <Form className="form-card" action="/preorders" onSuccess={r => navigate(`/preorders/${r.preorder.id}`, { flash: { text: 'Encomenda registrada.', kind: 'ok' } })}>
      <Field name="customer" label="Cliente" maxLength={120} required/>
      <div className="form-row"><div><Field name="phone" label="Telefone" inputMode="tel" required placeholder="(11) 99999-0000"/></div><div><Field name="email" label="E-mail (opcional)" type="email"/></div></div>
      <Field name="description" label="O que vai ser feito" maxLength={500} required placeholder="Bolo de chocolate 2 kg, escrito “Parabéns, Ana”"/>
      <div className="form-row"><div><Field name="value" label="Valor total (R$)" inputMode="decimal" required/></div><div><Field name="deposit" label="Sinal pago (R$)" inputMode="decimal" placeholder="0,00"/></div></div>
      <div className="form-row"><div><Field name="date" label="Data de retirada" type="date" fields={fields} required/></div><div><Field name="hour" label="Hora" type="time" fields={fields} required/></div></div>
      <Field name="note" label="Observação" maxLength={300}/>
      <p className="actions"><button className="btn" type="submit">Salvar encomenda</button><Link className="btn sec" to="/preorders">Cancelar</Link></p>
    </Form></>;
}

export function Preorder({ params }) {
  const res = useResource(`/preorders/${params.id}`);
  return <Loaded resource={res}>{({ preorder: e }) => <PreorderDetail e={e} reload={res.reload}/>}</Loaded>;
}

function PreorderDetail({ e, reload }) {
  useTitle(`Encomenda #${e.id}`);
  return <><h2>Encomenda #{e.id} <Status status={e.status}/></h2>
    <p className="page-description">Registrada em {dateTimeLabel(e.created_at)} por {e.created_by || '—'}</p>
    <div className="two-columns">
      <div className="detail-card"><p><strong>Cliente:</strong> {e.customer}<br/><strong>Telefone:</strong> {e.phone}{e.email && <><br/><strong>E-mail:</strong> {e.email}</>}</p>
        <p><strong>Pedido:</strong> {e.description}{e.note && <><br/><strong>Observação:</strong> {e.note}</>}</p>
        <p><strong>Retirada:</strong> {localDateTime(e.local_pickup)}</p></div>
      <div className="detail-card amounts"><dl className="totals"><dt>Valor</dt><dd>{currency(e.value)}</dd><dt>Sinal</dt><dd>{currency(e.deposit)}</dd><dt className="total">A receber</dt><dd className="total">{currency(e.balance)}</dd></dl></div>
    </div>
    <div className="actions"><Link className="btn sec" to="/preorders">Voltar</Link>{e.actions.map(a => <Action key={a} action={`/preorders/${e.id}/transitions`} body={{ action: a, from: e.status }} confirm={a === 'cancel' ? 'Cancelar esta encomenda?' : undefined} className={`btn ${a === 'cancel' ? 'danger' : ''}`} label={PREORDER_ACTIONS[a] || a} onSuccess={() => { notify('Status da encomenda atualizado.'); reload(); }}/>)}</div></>;
}
