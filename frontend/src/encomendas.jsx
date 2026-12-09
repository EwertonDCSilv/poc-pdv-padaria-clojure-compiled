import React from 'react';
import { dataHora, Field, Heading, moeda, Panel, Status } from './ui.jsx';

const ROTULOS = { AGENDADA: 'Agendadas', EM_PRODUCAO: 'Em produção', PRONTA: 'Prontas', ENTREGUE: 'Entregues', CANCELADA: 'Canceladas' };

const acoes = { produzir: 'Iniciar produção', pronta: 'Marcar pronta', entregar: 'Entregar ao cliente', cancelar: 'Cancelar' };
const horaDe = local => String(local).slice(11, 16);

function Cartao({ e, atrasada }) {
  return <li className={`encomenda-card ${atrasada ? 'atrasada' : ''}`}>
    <span className="encomenda-hora">{horaDe(e.retirada_local)}</span>
    <span className="encomenda-info"><a href={`/encomendas/${e.id}`}>{e.cliente}</a><small>{e.descricao}</small></span>
    <span className="encomenda-valor">{moeda(e.valor)}<small>{Number(e.saldo) > 0 ? `falta ${moeda(e.saldo)}` : 'pago'}</small></span>
    <Status status={e.status}/></li>;
}

export function Encomendas({ dados: d }) {
  const counts = Object.fromEntries(d.contagem.map(c => [c.status, c.n]));
  const atrasadas = new Set(d.atrasadas.map(e => e.id));
  return <><Heading title="Encomendas">Bolos, tortas e salgados com dia e hora para retirar.</Heading>
    <div className="toolbar-plain"><div className="acoes"><a className={`btn ${d.status ? 'sec' : ''}`} href="/encomendas">Agenda</a>{d.status_validos.map(s => <a key={s} className={`btn ${d.status === s ? '' : 'sec'}`} href={`/encomendas?status=${s}`}>{ROTULOS[s] || s} ({counts[s] || 0})</a>)}<a className="btn" href="/encomendas/nova">+ Nova encomenda</a></div></div>
    {!d.status && atrasadas.size > 0 && <p className="alerta" role="status">{atrasadas.size} encomenda(s) passaram do horário de retirada e ainda não foram entregues.</p>}
    {d.status
      ? <Panel title={ROTULOS[d.status] || d.status}>{d.lista.length ? <ul className="encomenda-lista">{d.lista.map(e => <Cartao key={e.id} e={e}/>)}</ul> : <p className="empty-state">Nenhuma encomenda neste status.</p>}</Panel>
      : d.agenda.length
        ? d.agenda.map(dia => <Panel key={dia.dia} title={dia.rotulo} description={`${dia.dia.split('-').reverse().join('/')} · ${dia.encomendas.length} encomenda(s) · ${moeda(dia.total)}`}><ul className="encomenda-lista">{dia.encomendas.map(e => <Cartao key={e.id} e={e} atrasada={atrasadas.has(e.id)}/>)}</ul></Panel>)
        : <p className="empty-state">Nenhuma encomenda em aberto. Que tal registrar a próxima?</p>}</>;
}

export function EncomendaForm({ dados: d }) {
  const f = d.campos, e = d.erros;
  return <><Heading title="Nova encomenda">Registre o pedido, o sinal e quando o cliente vem buscar. Com e-mail, o cliente recebe a confirmação, o lembrete da véspera e o aviso de pronta.</Heading>
    <form className="form-card" method="post" action="/encomendas">
      <Field name="cliente" label="Cliente" fields={f} errors={e} maxLength={120} required/>
      <div className="form-row"><div><Field name="telefone" label="Telefone" fields={f} errors={e} inputMode="tel" required placeholder="(11) 99999-0000"/></div><div><Field name="email" label="E-mail (opcional)" type="email" fields={f} errors={e}/></div></div>
      <Field name="descricao" label="O que vai ser feito" fields={f} errors={e} maxLength={500} required placeholder="Bolo de chocolate 2 kg, escrito “Parabéns, Ana”"/>
      <div className="form-row"><div><Field name="valor" label="Valor total (R$)" fields={f} errors={e} inputMode="decimal" required/></div><div><Field name="sinal" label="Sinal pago (R$)" fields={f} errors={e} inputMode="decimal" placeholder="0,00"/></div></div>
      <div className="form-row"><div><Field name="data" label="Data de retirada" type="date" fields={f} errors={e} required/></div><div><Field name="hora" label="Hora" type="time" fields={f} required/></div></div>
      <Field name="observacao" label="Observação" fields={f} maxLength={300}/>
      <p className="acoes"><button className="btn" type="submit">Salvar encomenda</button><a className="btn sec" href="/encomendas">Cancelar</a></p>
    </form></>;
}

export function Encomenda({ dados: { encomenda: e } }) {
  return <><h2>Encomenda #{e.id} <Status status={e.status}/></h2>
    <p className="page-description">Registrada em {dataHora(e.criado_em)} por {e.criado_por || '—'}</p>
    <div className="two-columns">
      <div className="detail-card"><p><strong>Cliente:</strong> {e.cliente}<br/><strong>Telefone:</strong> {e.telefone}{e.email && <><br/><strong>E-mail:</strong> {e.email}</>}</p>
        <p><strong>Pedido:</strong> {e.descricao}{e.observacao && <><br/><strong>Observação:</strong> {e.observacao}</>}</p>
        <p><strong>Retirada:</strong> {e.retirada_texto}</p></div>
      <div className="detail-card valores"><dl className="totais"><dt>Valor</dt><dd>{moeda(e.valor)}</dd><dt>Sinal</dt><dd>{moeda(e.sinal)}</dd><dt className="total">A receber</dt><dd className="total">{moeda(e.saldo)}</dd></dl></div>
    </div>
    <div className="acoes"><a className="btn sec" href="/encomendas">Voltar</a>{e.acoes.map(a => <form key={a} method="post" action={`/encomendas/${e.id}/status`} data-confirm={a === 'cancelar' ? 'Cancelar esta encomenda?' : undefined}><input type="hidden" name="acao" value={a}/><input type="hidden" name="de" value={e.status}/><button type="submit" className={`btn ${a === 'cancelar' ? 'perigo' : ''}`}>{acoes[a]}</button></form>)}</div></>;
}
