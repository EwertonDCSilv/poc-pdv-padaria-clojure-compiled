import React from 'react';
import { Bars, dataHora, Field, Heading, moeda, Panel, Shares, Stats, Status, Table } from './ui.jsx';

const BALCAO = '#16855c';
const IFOOD = '#a8640e';

function ListaEncomendas({ itens, vazio }) {
  if (!itens.length) return <p className="empty-state">{vazio}</p>;
  return <ul className="encomenda-lista">{itens.map(e => <li key={e.id} className="encomenda-card"><span className="encomenda-hora">{String(e.retirada_local).slice(11, 16)}</span><span className="encomenda-info"><a href={`/encomendas/${e.id}`}>{e.cliente}</a><small>{e.descricao}</small></span><Status status={e.status}/></li>)}</ul>;
}

export function Painel({ dados: d, usuario }) {
  const i = d.indicadores;
  return <><section className="resumo-operacao">
      <div><span className="resumo-data">{d.hoje_texto}</span><h1>Visão geral</h1><p>{d.caixa ? `Caixa aberto · ${d.caixa.terminal || 'Balcão'}` : 'Caixa fechado no seu terminal'}</p></div>
      <div className="resumo-acoes"><a className="btn sec" href="/encomendas/nova">Nova encomenda</a><a className="btn" href="/caixa">{d.caixa ? 'Acessar PDV' : 'Abrir caixa'}</a></div>
    </section>
    <Stats items={[['Vendido hoje', moeda(i.faturamento), 'Balcão + iFood'], ['Vendas no balcão', d.balcao.vendas, `Ticket médio ${moeda(i.ticket_medio)}`], ['Pedidos iFood', d.ifood.pedidos, `${d.pedidos_em_andamento} em andamento`]]}/>
    <div className="two-columns">
      <div>
        <Panel title="Caixa" action={<a className="btn" href="/caixa">{d.caixa ? 'Ir para o PDV' : 'Abrir caixa'}</a>}><p className="panel-text">{d.caixa ? `Caixa #${d.caixa.id} ${d.caixa.terminal ? `(${d.caixa.terminal}) ` : ''}aberto por ${d.caixa.aberto_por} desde ${dataHora(d.caixa.aberto_em)}.` : 'Nenhum caixa aberto no seu terminal.'}{d.caixas_abertos != null && ` ${d.caixas_abertos} caixa(s) aberto(s) na rede.`}</p></Panel>
        {d.lojas?.length > 0 && <Panel title="Lojas hoje" description="Vendas de balcão pagas, por loja.">{d.lojas.some(l => Number(l.total) > 0) ? <Shares rows={d.lojas.map(l => ({ label: l.loja, value: l.total, text: `${moeda(l.total)} · ${l.n} venda(s)` }))}/> : <p className="empty-state">Nenhuma venda paga hoje.</p>}</Panel>}
        <Panel title="Encomendas para hoje" action={<a className="btn sec" href="/encomendas">Agenda</a>}><ListaEncomendas itens={d.encomendas_hoje} vazio="Nenhuma encomenda para hoje."/></Panel>
        <Panel title="Para amanhã"><ListaEncomendas itens={d.encomendas_amanha} vazio="Nenhuma encomenda para amanhã."/></Panel>
      </div>
      <div>
        <Panel title="Repor estoque" description="Produtos abaixo do estoque mínimo.">{d.estoque_baixo.length ? <ul className="repor">{d.estoque_baixo.map(p => <li key={`${p.loja_id}-${p.id}`}><a href={`/produtos/${p.id}`}>{p.nome}</a> <small>{p.loja}</small><span className="baixo">{p.estoque} / {p.estoque_minimo}</span></li>)}</ul> : <p className="empty-state">Tudo abastecido.</p>}</Panel>
        <Panel title="Mais vendidos" description="Últimos 30 dias, balcão + iFood.">{d.top.length ? <Shares rows={d.top.map(p => ({ label: p.nome, value: p.faturamento, text: `${moeda(p.faturamento)} · ${p.quantidade} un.` }))}/> : <p className="empty-state">Sem vendas no período.</p>}</Panel>
        {d.outbox && <Panel title="Integrações" description="Outbox de eventos Kafka e e-mails (padaria-tarefas)."><p className="panel-text">{d.outbox.pendentes} pendente(s){d.outbox.com_erro > 0 && <span className="baixo"> · {d.outbox.com_erro} com erro</span>} · {d.outbox.enviadas_hoje} enviada(s) hoje.</p></Panel>}
      </div>
    </div></>;
}

function periodo(dias) {
  const fim = new Date();
  const ini = new Date(fim.getTime() - (dias - 1) * 86400000);
  const iso = d => new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Sao_Paulo' }).format(d);
  return `/relatorios?de=${iso(ini)}&ate=${iso(fim)}`;
}

export function Relatorios({ dados: d }) {
  const i = d.indicadores, b = d.balcao;
  const total = d.por_forma.reduce((s, f) => s + Number(f.total), 0);
  return <><Heading title="Relatórios">Vendas de {d.de.split('-').reverse().join('/')} a {d.ate.split('-').reverse().join('/')}.</Heading>
    <div className="toolbar-plain"><form method="get" action="/relatorios" className="acoes"><input type="date" name="de" aria-label="De" defaultValue={d.de}/><input type="date" name="ate" aria-label="Até" defaultValue={d.ate}/><button className="btn sec" type="submit">Filtrar</button>
      <a className="btn sec" href={periodo(1)}>Hoje</a><a className="btn sec" href={periodo(7)}>7 dias</a><a className="btn sec" href={periodo(30)}>30 dias</a>
      <a className="btn sec" href={`/api/relatorios/vendas.csv?de=${d.de}&ate=${d.ate}`} download>Exportar CSV</a></form>
      <form method="post" action="/relatorios/resumo"><button className="btn" type="submit">Enviar resumo de hoje por e-mail</button></form></div>
    <Stats items={[['Faturamento', moeda(i.faturamento), 'Balcão + iFood'], ['Ticket médio no balcão', moeda(i.ticket_medio), `${b.vendas} vendas`], ['iFood', moeda(d.ifood.faturamento), `${d.ifood.pedidos} pedidos · ticket ${moeda(i.ticket_medio_ifood)}`]]}/>
    <Stats items={[['Descontos concedidos', moeda(b.descontos), 'No balcão'], ['Cancelamentos', b.canceladas, moeda(b.valor_cancelado)], ['Perdas de estoque', `${d.perdas.unidades} un.`, `${moeda(d.perdas.valor)} a preço de venda`]]}/>
    <Panel title="Faturamento por dia"><Bars data={d.serie} label={x => x.rotulo} series={[['balcao', 'Balcão', BALCAO], ['ifood', 'iFood', IFOOD]]}/></Panel>
    <div className="two-columns">
      <Panel title="Vendas por hora" description="Balcão, vendas pagas."><Bars data={d.horas} label={x => `${x.hora}h`} series={[['total', 'Faturamento', BALCAO]]}/></Panel>
      <Panel title="Formas de pagamento" description={total ? `${moeda(total)} no balcão` : undefined}>{d.por_forma.length ? <Shares rows={d.por_forma.map(f => ({ label: f.rotulo, value: f.total, text: `${moeda(f.total)} · ${f.percentual}%` }))}/> : <p className="empty-state">Sem vendas no período.</p>}</Panel>
    </div>
    <div className="two-columns">
      <Panel title="Mais vendidos"><Table head={['PRODUTO', 'UNIDADES', 'FATURAMENTO']} numeric={[1, 2]} empty="Sem vendas no período." rows={d.top.map(p => [p.nome, p.quantidade, moeda(p.faturamento)])}/></Panel>
      <Panel title="Encomendas"><p className="panel-text">{d.encomendas.encomendas} registrada(s) no período · sinais recebidos {moeda(d.encomendas.sinais)} · entregues somam {moeda(d.encomendas.entregues)}.</p></Panel>
    </div></>;
}

export function Auditoria({ dados: d }) {
  return <><Heading title="Auditoria">Quem fez o quê, e quando. Os últimos 200 registros.</Heading>
    <div className="toolbar-plain"><form method="get" action="/auditoria" className="acoes"><select name="acao" aria-label="Área" defaultValue={d.acao}><option value="">Todas as áreas</option>{d.acoes.map(a => <option key={a} value={a}>{a}</option>)}</select><input name="usuario" aria-label="Usuário" placeholder="Usuário" defaultValue={d.usuario}/><button className="btn sec" type="submit">Filtrar</button></form></div>
    <Panel title="Registros"><Table head={['QUANDO', 'USUÁRIO', 'AÇÃO', 'REGISTRO', 'DETALHE']} empty="Nenhum registro."
      rows={d.registros.map(r => [dataHora(r.criado_em), r.usuario_nome || '—', <code>{r.acao}</code>, r.entidade ? `${r.entidade} #${r.entidade_id}` : '', <span className="detalhe">{r.detalhe}</span>])}/></Panel></>;
}

export function Conta({ dados: d }) {
  return <><Heading title="Minha conta">{d.conta.nome} · {d.conta.email} · {d.conta.papel === 'admin' ? 'Administrador' : 'Atendente'}</Heading>
    <form className="form-card compact" method="post" action="/conta/senha"><h3>Trocar senha</h3>
      <Field name="atual" label="Senha atual" type="password" errors={d.erros} autoComplete="current-password" required/>
      <Field name="nova" label="Nova senha" type="password" errors={d.erros} autoComplete="new-password" minLength={8} required/>
      <Field name="confirmacao" label="Confirme a nova senha" type="password" errors={d.erros} autoComplete="new-password" required/>
      <p><button className="btn" type="submit">Trocar senha</button></p></form></>;
}
