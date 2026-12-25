import React from 'react';
import { Bars, dateTimeLabel, Field, Heading, currency, Panel, Shares, Stats, Status, Table } from './ui.jsx';

const COUNTER = '#16855c';
const IFOOD = '#a8640e';

function ListPreorders({ items, blank }) {
  if (!items.length) return <p className="empty-state">{blank}</p>;
  return <ul className="preorder-list">{items.map(e => <li key={e.id} className="preorder-card"><span className="preorder-hour">{String(e.local_pickup).slice(11, 16)}</span><span className="preorder-info"><a href={`/preorders/${e.id}`}>{e.customer}</a><small>{e.description}</small></span><Status status={e.status}/></li>)}</ul>;
}

export function Dashboard({ data: d, user }) {
  const i = d.indicators;
  return <><section className="summary-operation">
      <div><span className="summary-date">{d.today_text}</span><h1>Visão geral</h1><p>{d.register ? `Caixa aberto · ${d.register.terminal || 'Balcão'}` : 'Caixa fechado no seu terminal'}</p></div>
      <div className="summary-actions"><a className="btn sec" href="/preorders/new">Nova encomenda</a><a className="btn" href="/register">{d.register ? 'Acessar PDV' : 'Abrir caixa'}</a></div>
    </section>
    <Stats items={[['Vendido hoje', currency(i.revenue), 'Balcão + iFood'], ['Vendas no balcão', d.counter.sales, `Ticket médio ${currency(i.average_ticket)}`], ['Pedidos iFood', d.ifood.orders, `${d.orders_in_progress} em andamento`]]}/>
    <div className="two-columns">
      <div>
        <Panel title="Caixa" action={<a className="btn" href="/register">{d.register ? 'Ir para o PDV' : 'Abrir caixa'}</a>}><p className="panel-text">{d.register ? `Caixa #${d.register.id} ${d.register.terminal ? `(${d.register.terminal}) ` : ''}aberto por ${d.register.opened_by} desde ${dateTimeLabel(d.register.opened_at)}.` : 'Nenhum caixa aberto no seu terminal.'}{d.open_registers != null && ` ${d.open_registers} caixa(s) aberto(s) na rede.`}</p></Panel>
        {d.stores?.length > 0 && <Panel title="Lojas hoje" description="Vendas de balcão pagas, por loja.">{d.stores.some(l => Number(l.total) > 0) ? <Shares rows={d.stores.map(l => ({ label: l.store, value: l.total, text: `${currency(l.total)} · ${l.n} venda(s)` }))}/> : <p className="empty-state">Nenhuma venda paga hoje.</p>}</Panel>}
        <Panel title="Encomendas para hoje" action={<a className="btn sec" href="/preorders">Agenda</a>}><ListPreorders items={d.preorders_today} blank="Nenhuma encomenda para hoje."/></Panel>
        <Panel title="Para amanhã"><ListPreorders items={d.preorders_tomorrow} blank="Nenhuma encomenda para amanhã."/></Panel>
      </div>
      <div>
        <Panel title="Repor estoque" description="Produtos abaixo do estoque mínimo.">{d.low_stock.length ? <ul className="restock">{d.low_stock.map(p => <li key={`${p.store_id}-${p.id}`}><a href={`/products/${p.id}`}>{p.name}</a> <small>{p.store}</small><span className="low">{p.stock} / {p.minimum_stock}</span></li>)}</ul> : <p className="empty-state">Tudo abastecido.</p>}</Panel>
        <Panel title="Mais vendidos" description="Últimos 30 dias, balcão + iFood.">{d.top.length ? <Shares rows={d.top.map(p => ({ label: p.name, value: p.revenue, text: `${currency(p.revenue)} · ${p.quantity} un.` }))}/> : <p className="empty-state">Sem vendas no período.</p>}</Panel>
        {d.outbox && <Panel title="Integrações" description="Outbox de eventos Kafka e e-mails (bakery-jobs)."><p className="panel-text">{d.outbox.pending} pendente(s){d.outbox.with_error > 0 && <span className="low"> · {d.outbox.with_error} com erro</span>} · {d.outbox.sent_today} enviada(s) hoje.</p></Panel>}
      </div>
    </div></>;
}

function period(days) {
  const end = new Date();
  const ini = new Date(end.getTime() - (days - 1) * 86400000);
  const iso = d => new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Sao_Paulo' }).format(d);
  return `/reports?from=${iso(ini)}&to=${iso(end)}`;
}

export function Reports({ data: d }) {
  const i = d.indicators, b = d.counter;
  const total = d.by_method.reduce((s, f) => s + Number(f.total), 0);
  return <><Heading title="Relatórios">Vendas de {d.from.split('-').reverse().join('/')} a {d.to.split('-').reverse().join('/')}.</Heading>
    <div className="toolbar-plain"><form method="get" action="/reports" className="actions"><input type="date" name="from" aria-label="De" defaultValue={d.from}/><input type="date" name="to" aria-label="Até" defaultValue={d.to}/><button className="btn sec" type="submit">Filtrar</button>
      <a className="btn sec" href={period(1)}>Hoje</a><a className="btn sec" href={period(7)}>7 dias</a><a className="btn sec" href={period(30)}>30 dias</a>
      <a className="btn sec" href={`/api/reports/sales.csv?from=${d.from}&to=${d.to}`} download>Exportar CSV</a></form>
      <form method="post" action="/reports/summary"><button className="btn" type="submit">Enviar resumo de hoje por e-mail</button></form></div>
    <Stats items={[['Faturamento', currency(i.revenue), 'Balcão + iFood'], ['Ticket médio no balcão', currency(i.average_ticket), `${b.sales} vendas`], ['iFood', currency(d.ifood.revenue), `${d.ifood.orders} pedidos · ticket ${currency(i.ifood_average_ticket)}`]]}/>
    <Stats items={[['Descontos concedidos', currency(b.discounts), 'No balcão'], ['Cancelamentos', b.cancelled, currency(b.cancelled_value)], ['Perdas de estoque', `${d.losses.units} un.`, `${currency(d.losses.value)} a preço de venda`]]}/>
    <Panel title="Faturamento por dia"><Bars data={d.series} label={x => x.label} series={[['counter', 'Balcão', COUNTER], ['ifood', 'iFood', IFOOD]]}/></Panel>
    <div className="two-columns">
      <Panel title="Vendas por hora" description="Balcão, vendas pagas."><Bars data={d.hours} label={x => `${x.hour}h`} series={[['total', 'Faturamento', COUNTER]]}/></Panel>
      <Panel title="Formas de pagamento" description={total ? `${currency(total)} no balcão` : undefined}>{d.by_method.length ? <Shares rows={d.by_method.map(f => ({ label: f.label, value: f.total, text: `${currency(f.total)} · ${f.percent}%` }))}/> : <p className="empty-state">Sem vendas no período.</p>}</Panel>
    </div>
    <div className="two-columns">
      <Panel title="Mais vendidos"><Table head={['PRODUTO', 'UNIDADES', 'FATURAMENTO']} numeric={[1, 2]} empty="Sem vendas no período." rows={d.top.map(p => [p.name, p.quantity, currency(p.revenue)])}/></Panel>
      <Panel title="Encomendas"><p className="panel-text">{d.preorders.preorders} registrada(s) no período · sinais recebidos {currency(d.preorders.deposits)} · entregues somam {currency(d.preorders.delivered)}.</p></Panel>
    </div></>;
}

export function Audit({ data: d }) {
  return <><Heading title="Auditoria">Quem fez o quê, e quando. Os últimos 200 registros.</Heading>
    <div className="toolbar-plain"><form method="get" action="/audit" className="actions"><select name="action" aria-label="Área" defaultValue={d.action}><option value="">Todas as áreas</option>{d.actions.map(a => <option key={a} value={a}>{a}</option>)}</select><input name="user" aria-label="Usuário" placeholder="Usuário" defaultValue={d.user}/><button className="btn sec" type="submit">Filtrar</button></form></div>
    <Panel title="Registros"><Table head={['QUANDO', 'USUÁRIO', 'AÇÃO', 'REGISTRO', 'DETALHE']} empty="Nenhum registro."
      rows={d.records.map(r => [dateTimeLabel(r.created_at), r.user_name || '—', <code>{r.action}</code>, r.entity ? `${r.entity} #${r.entity_id}` : '', <span className="detail">{r.detail}</span>])}/></Panel></>;
}

export function Account({ data: d }) {
  return <><Heading title="Minha conta">{d.account.name} · {d.account.email} · {d.account.role === 'admin' ? 'Administrador' : 'Atendente'}</Heading>
    <form className="form-card compact" method="post" action="/account/password"><h3>Trocar senha</h3>
      <Field name="current" label="Senha atual" type="password" errors={d.errors} autoComplete="current-password" required/>
      <Field name="new" label="Nova senha" type="password" errors={d.errors} autoComplete="new-password" minLength={8} required/>
      <Field name="confirmation" label="Confirme a nova senha" type="password" errors={d.errors} autoComplete="new-password" required/>
      <p><button className="btn" type="submit">Trocar senha</button></p></form></>;
}
