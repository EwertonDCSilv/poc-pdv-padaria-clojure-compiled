import React from 'react';
import { Link, notify, queryString, useLocation } from './router.js';
import { localDateTime, longDate, todayIso, addDays, dateBr, PAYMENT_METHODS } from './labels.js';
import { Action, Bars, currency, dateTimeLabel, Field, Form, Heading, Loaded, Panel, SearchForm, Shares, Stats, Status, Table, useResource, useSession, useTitle } from './ui.jsx';

const COUNTER = '#16855c';
const IFOOD = '#a8640e';

function ListPreorders({ items, blank }) {
  if (!items.length) return <p className="empty-state">{blank}</p>;
  return <ul className="preorder-list">{items.map(e => <li key={e.id} className="preorder-card"><span className="preorder-hour">{localDateTime(e.local_pickup).slice(11)}</span><span className="preorder-info"><Link to={`/preorders/${e.id}`}>{e.customer}</Link><small>{e.description}</small></span><Status status={e.status}/></li>)}</ul>;
}

export function Dashboard() {
  const res = useResource('/dashboard', { poll: 30000 });
  useTitle('Painel');
  return <Loaded resource={res}>{d => {
    const i = d.indicators;
    return <><section className="summary-operation">
        <div><span className="summary-date">{longDate(todayIso())}</span><h1>Visão geral</h1><p>{d.register ? `Caixa aberto · ${d.register.terminal || 'Balcão'}` : 'Caixa fechado no seu terminal'}</p></div>
        <div className="summary-actions"><Link className="btn sec" to="/preorders/new">Nova encomenda</Link><Link className="btn" to="/register">{d.register ? 'Acessar PDV' : 'Abrir caixa'}</Link></div>
      </section>
      <Stats items={[['Vendido hoje', currency(i.revenue), 'Balcão + iFood'], ['Vendas no balcão', d.counter.sales, `Ticket médio ${currency(i.average_ticket)}`], ['Pedidos iFood', d.ifood.orders, `${d.orders_in_progress} em andamento`]]}/>
      <div className="two-columns">
        <div>
          <Panel title="Caixa" action={<Link className="btn" to="/register">{d.register ? 'Ir para o PDV' : 'Abrir caixa'}</Link>}><p className="panel-text">{d.register ? `Caixa #${d.register.id} ${d.register.terminal ? `(${d.register.terminal}) ` : ''}aberto por ${d.register.opened_by} desde ${dateTimeLabel(d.register.opened_at)}.` : 'Nenhum caixa aberto no seu terminal.'}{d.open_registers != null && ` ${d.open_registers} caixa(s) aberto(s) na rede.`}</p></Panel>
          {d.stores?.length > 0 && <Panel title="Lojas hoje" description="Vendas de balcão pagas, por loja.">{d.stores.some(l => Number(l.total) > 0) ? <Shares rows={d.stores.map(l => ({ label: l.store, value: l.total, text: `${currency(l.total)} · ${l.n} venda(s)` }))}/> : <p className="empty-state">Nenhuma venda paga hoje.</p>}</Panel>}
          <Panel title="Encomendas para hoje" action={<Link className="btn sec" to="/preorders">Agenda</Link>}><ListPreorders items={d.preorders_today} blank="Nenhuma encomenda para hoje."/></Panel>
          <Panel title="Para amanhã"><ListPreorders items={d.preorders_tomorrow} blank="Nenhuma encomenda para amanhã."/></Panel>
        </div>
        <div>
          <Panel title="Repor estoque" description="Produtos abaixo do estoque mínimo.">{d.low_stock.length ? <ul className="restock">{d.low_stock.map(p => <li key={`${p.store_id}-${p.id}`}><Link to={`/products/${p.id}`}>{p.name}</Link> <small>{p.store}</small><span className="low">{p.stock} / {p.minimum_stock}</span></li>)}</ul> : <p className="empty-state">Tudo abastecido.</p>}</Panel>
          <Panel title="Mais vendidos" description="Últimos 30 dias, balcão + iFood.">{d.top.length ? <Shares rows={d.top.map(p => ({ label: p.name, value: p.revenue, text: `${currency(p.revenue)} · ${p.quantity} un.` }))}/> : <p className="empty-state">Sem vendas no período.</p>}</Panel>
          {d.outbox && <Panel title="Integrações" description="Outbox de eventos Kafka e e-mails (bakery-jobs)."><p className="panel-text">{d.outbox.pending} pendente(s){d.outbox.with_error > 0 && <span className="low"> · {d.outbox.with_error} com erro</span>} · {d.outbox.sent_today} enviada(s) hoje.</p></Panel>}
        </div>
      </div></>;
  }}</Loaded>;
}

function period(days) {
  const to = todayIso();
  return `/reports${queryString({ from: addDays(to, 1 - days), to })}`;
}

export function Reports() {
  const { search } = useLocation();
  const q = new URLSearchParams(search);
  const res = useResource(`/reports${queryString({ from: q.get('from'), to: q.get('to') })}`);
  return <Loaded resource={res}>{d => {
    const i = d.indicators, b = d.counter;
    const total = d.by_method.reduce((s, f) => s + Number(f.total), 0);
    return <><Heading title="Relatórios">Vendas de {dateBr(d.from)} a {dateBr(d.to)}.</Heading>
      <div className="toolbar-plain"><SearchForm to="/reports"><input type="date" name="from" aria-label="De" defaultValue={d.from}/><input type="date" name="to" aria-label="Até" defaultValue={d.to}/><button className="btn sec" type="submit">Filtrar</button>
        <Link className="btn sec" to={period(1)}>Hoje</Link><Link className="btn sec" to={period(7)}>7 dias</Link><Link className="btn sec" to={period(30)}>30 dias</Link>
        <a className="btn sec" href={`/api/reports/sales.csv${queryString({ from: d.from, to: d.to })}`} download>Exportar CSV</a></SearchForm>
        <Action action="/reports/summary" label="Enviar resumo de hoje por e-mail" onSuccess={() => notify('Resumo do dia enfileirado; o e-mail sai em instantes.')}/></div>
      <Stats items={[['Faturamento', currency(i.revenue), 'Balcão + iFood'], ['Ticket médio no balcão', currency(i.average_ticket), `${b.sales} vendas`], ['iFood', currency(d.ifood.revenue), `${d.ifood.orders} pedidos · ticket ${currency(i.ifood_average_ticket)}`]]}/>
      <Stats items={[['Descontos concedidos', currency(b.discounts), 'No balcão'], ['Cancelamentos', b.cancelled, currency(b.cancelled_value)], ['Perdas de estoque', `${d.losses.units} un.`, `${currency(d.losses.value)} a preço de venda`]]}/>
      <Panel title="Faturamento por dia"><Bars data={d.series} label={x => x.label} series={[['counter', 'Balcão', COUNTER], ['ifood', 'iFood', IFOOD]]}/></Panel>
      <div className="two-columns">
        <Panel title="Vendas por hora" description="Balcão, vendas pagas."><Bars data={d.hours} label={x => `${x.hour}h`} series={[['total', 'Faturamento', COUNTER]]}/></Panel>
        <Panel title="Formas de pagamento" description={total ? `${currency(total)} no balcão` : undefined}>{d.by_method.length ? <Shares rows={d.by_method.map(f => ({ label: PAYMENT_METHODS[f.method] || f.label, value: f.total, text: `${currency(f.total)} · ${f.percent}%` }))}/> : <p className="empty-state">Sem vendas no período.</p>}</Panel>
      </div>
      <div className="two-columns">
        <Panel title="Mais vendidos"><Table head={['PRODUTO', 'UNIDADES', 'FATURAMENTO']} numeric={[1, 2]} empty="Sem vendas no período." rows={d.top.map(p => [p.name, p.quantity, currency(p.revenue)])}/></Panel>
        <Panel title="Encomendas"><p className="panel-text">{d.preorders.preorders} registrada(s) no período · sinais recebidos {currency(d.preorders.deposits)} · entregues somam {currency(d.preorders.delivered)}.</p></Panel>
      </div></>;
  }}</Loaded>;
}

export function Audit() {
  const { search } = useLocation();
  const q = new URLSearchParams(search);
  const res = useResource(`/audit${queryString({ action: q.get('action'), user: q.get('user') })}`);
  return <Loaded resource={res}>{d => <><Heading title="Auditoria">Quem fez o quê, e quando. Os últimos 200 registros.</Heading>
    <div className="toolbar-plain"><SearchForm to="/audit"><select name="action" aria-label="Área" defaultValue={d.action}><option value="">Todas as áreas</option>{d.actions.map(a => <option key={a} value={a}>{a}</option>)}</select><input name="user" aria-label="Usuário" placeholder="Usuário" defaultValue={d.user}/><button className="btn sec" type="submit">Filtrar</button></SearchForm></div>
    <Panel title="Registros"><Table head={['QUANDO', 'USUÁRIO', 'AÇÃO', 'REGISTRO', 'DETALHE']} empty="Nenhum registro."
      rows={d.records.map(r => [dateTimeLabel(r.created_at), r.user_name || '—', <code>{r.action}</code>, r.entity ? `${r.entity} #${r.entity_id}` : '', <span className="detail">{r.detail}</span>])}/></Panel></>}</Loaded>;
}

export function Account() {
  const { user } = useSession();
  return <><Heading title="Minha conta">{user.name} · {user.email} · {user.role === 'admin' ? 'Administrador' : 'Atendente'}</Heading>
    <Form className="form-card compact" action="/account/password" method="PUT" onSuccess={(_, form) => { form.reset(); notify('Senha trocada. As outras sessões desta conta foram encerradas.'); }}><h3>Trocar senha</h3>
      <Field name="current" label="Senha atual" type="password" autoComplete="current-password" required/>
      <Field name="new" label="Nova senha" type="password" autoComplete="new-password" minLength={8} required/>
      <Field name="confirmation" label="Confirme a nova senha" type="password" autoComplete="new-password" required/>
      <p><button className="btn" type="submit">Trocar senha</button></p></Form></>;
}
