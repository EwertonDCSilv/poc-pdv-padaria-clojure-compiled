import React, { useMemo, useState } from 'react';
import { centavos, descontoCentavos } from './dinheiro.js';
import { aplicar, regraDoProduto } from './promocoes.js';
import { admin, dataHora, Field, Heading, hora, moeda, Panel, Status, Table } from './ui.jsx';

const real = cents => moeda(cents / 100);
const FORMAS = { dinheiro: 'Dinheiro', debito: 'Débito', credito: 'Crédito', pix: 'PIX' };


function Conferencia({ c }) {
  const rows = [['Fundo de troco', moeda(c.fundo)], ...c.formas.map(f => [`${f.rotulo} (${f.n})`, moeda(f.total)]), ['Suprimentos', moeda(c.suprimentos)], ['Sangrias', `− ${moeda(c.sangrias)}`], [<strong>Dinheiro esperado na gaveta</strong>, <strong>{moeda(c.esperado_dinheiro)}</strong>]];
  if (c.contado_dinheiro) rows.push(['Dinheiro contado', moeda(c.contado_dinheiro)], ['Diferença', <span className={Number(c.diferenca) < 0 ? 'baixo' : ''}>{moeda(c.diferenca)}</span>]);
  return <Table head={['ITEM', 'VALOR']} numeric={[1]} rows={rows}/>;
}

function VendasTabela({ vendas, empty = 'Nenhuma venda neste caixa ainda.' }) {
  return <Table head={['VENDA', 'HORA', 'FORMA', 'TOTAL', 'STATUS']} numeric={[3]} empty={empty}
    rows={vendas.map(v => [<a href={`/caixa/vendas/${v.id}`}>#{v.id}</a>, hora(v.criado_em), FORMAS[v.forma] || v.forma, moeda(v.total), <Status status={v.status}/>])}/>;
}

export function CaixaTerminal({ dados: d }) {
  const lojas = [...new Set(d.terminais.map(t => t.loja))];
  return <><Heading title="Em qual terminal você está?">Cada terminal é um caixa físico, com gaveta e caixa próprios. A escolha fica na sua sessão.</Heading>
    {!d.terminais.length && <p className="empty-state">Nenhum terminal ativo. Um administrador cadastra terminais em Lojas.</p>}
    {lojas.map(loja => <Panel key={loja} title={loja}><div className="produto-grid">{d.terminais.filter(t => t.loja === loja).map(t =>
      <form key={t.id} method="post" action="/caixa/terminal"><input type="hidden" name="terminal_id" value={t.id}/>
        <button type="submit" className={`produto-card ${d.atual === t.id ? 'on' : ''}`}><span className="produto-nome">{t.nome}</span><small>{t.caixa_aberto ? 'caixa aberto' : 'caixa fechado'}</small>{d.atual === t.id && <span className="badge">✓</span>}</button></form>)}</div></Panel>)}</>;
}

const trocar = <a className="btn sec" href="/caixa/terminal">Trocar terminal</a>;

export function CaixaFechado({ dados: d }) {
  return <><Heading title="Caixa fechado">{d.terminal && `${d.terminal.loja} · ${d.terminal.nome}. `}Abra o caixa com o fundo de troco para começar a vender no balcão.</Heading>
    <p className="acoes">{trocar}</p>
    <form className="form-card compact" method="post" action="/caixa/abrir"><Field name="fundo" label="Fundo de troco (R$)" fields={{ fundo: '100,00' }} inputMode="decimal" required/><p><button className="btn" type="submit">Abrir caixa</button></p></form>
    <Panel title="Últimos fechamentos" description="Esperado × contado em dinheiro.">
      <Table head={['CAIXA', 'ABERTO', 'FECHADO', 'ESPERADO', 'CONTADO']} numeric={[3, 4]} empty="Nenhum caixa fechado ainda."
        rows={d.historico.map(c => [<a href={`/caixa/${c.id}`}>#{c.id}</a>, `${dataHora(c.aberto_em)} · ${c.aberto_por}`, `${dataHora(c.fechado_em)} · ${c.fechado_por}`, moeda(c.esperado_dinheiro), moeda(c.contado_dinheiro)])}/>
    </Panel></>;
}

function Catalogo({ produtos, qtd, mudar, promocoes, agora }) {
  const [busca, setBusca] = useState('');
  const [categoria, setCategoria] = useState('');
  const categorias = [...new Set(produtos.map(p => p.categoria))];
  const termo = busca.trim().toLowerCase();
  const visiveis = produtos.filter(p => (!categoria || p.categoria === categoria) && (!termo || p.nome.toLowerCase().includes(termo)));
  return <section className="panel pdv-catalogo">
    <div className="toolbar"><div className="acoes"><input type="search" aria-label="Buscar produto" placeholder="Buscar produto…" value={busca} onChange={e => setBusca(e.target.value)}/>
      <div className="chips">{['', ...categorias].map(c => <button type="button" key={c || 'todas'} className={`chip ${categoria === c ? 'on' : ''}`} aria-pressed={categoria === c} onClick={() => setCategoria(c)}>{c || 'Todas'}</button>)}</div></div></div>
    <div className="produto-grid">{visiveis.map(p => {
      const esgotado = p.estoque <= (qtd[p.id] || 0);
      return <button type="button" key={p.id} className="produto-card" disabled={esgotado} onClick={() => mudar(p.id, 1)} aria-label={`Adicionar ${p.nome}`}>
        <span className="produto-nome">{p.nome}</span><span className="produto-preco">{moeda(p.preco)}</span>
        {regraDoProduto(p, promocoes, agora.dia, agora.hora) && <span className="tag promo">{regraDoProduto(p, promocoes, agora.dia, agora.hora)}</span>}
        <small className={p.estoque < p.estoque_minimo ? 'baixo' : ''}>{p.estoque > 0 ? `${p.estoque - (qtd[p.id] || 0)} disponíveis` : 'sem estoque'}</small>
        {qtd[p.id] > 0 && <span className="badge">{qtd[p.id]}</span>}</button>;
    })}{!visiveis.length && <p className="empty-state">Nenhum produto encontrado.</p>}</div>
  </section>;
}

function Cupom({ d, qtd, mudar }) {
  const [forma, setForma] = useState(d.campos.forma || 'dinheiro');
  const [desconto, setDesconto] = useState(d.campos.desconto || '');
  const [recebido, setRecebido] = useState(d.campos.recebido || '');
  const itens = aplicar(d.produtos.filter(p => qtd[p.id] > 0).map(p => ({ ...p, produto_id: p.id, quantidade: qtd[p.id], preco: Math.round(Number(p.preco) * 100) })), d.promocoes || [], d.agora?.dia, d.agora?.hora);
  const subtotal = itens.reduce((s, i) => s + i.preco * i.quantidade, 0);
  const promo = itens.reduce((s, i) => s + i.desconto, 0);
  const liquido = subtotal - promo;
  const total = Math.max(0, liquido - descontoCentavos(desconto, liquido));
  const rec = centavos(recebido);
  const troco = forma === 'dinheiro' && !Number.isNaN(rec) ? rec - total : null;
  const e = d.erros || {};
  return <form className="panel cupom" method="post" action="/caixa/vendas">
    <div className="panel-heading"><div><h3>Venda atual</h3><p>{itens.length ? `${itens.length} ${itens.length === 1 ? 'item' : 'itens'}` : 'Toque nos produtos para adicionar.'}</p></div></div>
    {e.itens && <p className="alerta" role="alert">{e.itens}</p>}
    <ul className="cupom-itens">{itens.map(p => <li key={p.id}><input type="hidden" name={`q_${p.id}`} value={qtd[p.id]}/>
      <span className="cupom-nome">{p.nome}<small>{real(p.preco)} un.</small>{p.promocao && <small className="promo">{p.promocao}: − {real(p.desconto)}</small>}</span>
      <span className="stepper"><button type="button" className="icon-button" aria-label={`Menos ${p.nome}`} onClick={() => mudar(p.id, -1)}>−</button><span aria-live="polite">{qtd[p.id]}</span><button type="button" className="icon-button" aria-label={`Mais ${p.nome}`} disabled={qtd[p.id] >= p.estoque} onClick={() => mudar(p.id, 1)}>+</button></span>
      <span className="num">{real(p.preco * p.quantidade)}</span></li>)}</ul>
    <div className="cupom-corpo">
      <label htmlFor="desconto">Desconto</label><input id="desconto" name="desconto" placeholder="2,00 ou 10%" value={desconto} onChange={ev => setDesconto(ev.target.value)} aria-invalid={Boolean(e.desconto)}/>{e.desconto && <div className="erro">{e.desconto}</div>}
      <fieldset className="formas"><legend>Pagamento</legend>{d.formas.map(f => <label key={f.valor} className={`forma ${forma === f.valor ? 'on' : ''}`}><input type="radio" name="forma" value={f.valor} checked={forma === f.valor} onChange={() => setForma(f.valor)}/>{f.rotulo}</label>)}</fieldset>{e.forma && <div className="erro">{e.forma}</div>}
      <label htmlFor="cpf">CPF na nota (opcional)</label><input id="cpf" name="cpf" inputMode="numeric" placeholder="000.000.000-00" defaultValue={d.campos.cpf || ''} aria-invalid={Boolean(e.cpf)}/>{e.cpf && <div className="erro">{e.cpf}</div>}
      {forma === 'dinheiro' && <><label htmlFor="recebido">Recebido em dinheiro</label><input id="recebido" name="recebido" inputMode="decimal" placeholder="Vazio = valor exato" value={recebido} onChange={ev => setRecebido(ev.target.value)} aria-invalid={Boolean(e.recebido)}/>{e.recebido && <div className="erro">{e.recebido}</div>}</>}
      <dl className="totais"><dt>Subtotal</dt><dd>{real(subtotal)}</dd>{promo > 0 && <><dt>Promoções</dt><dd>− {real(promo)}</dd></>}<dt>Desconto</dt><dd>− {real(liquido - total)}</dd><dt className="total">Total</dt><dd className="total">{real(total)}</dd>{troco !== null && <><dt>Troco</dt><dd className={troco < 0 ? 'baixo' : ''}>{troco < 0 ? 'falta ' + real(-troco) : real(troco)}</dd></>}</dl>
      <button className="btn btn-grande" type="submit" disabled={!itens.length}>{forma === 'pix' ? 'Gerar cobrança PIX' : 'Registrar venda'}</button>
    </div>
  </form>;
}

export function Caixa({ dados: d }) {
  const inicial = useMemo(() => Object.fromEntries(d.produtos.map(p => [p.id, Math.min(Number(d.campos[`q_${p.id}`]) || 0, p.estoque)])), [d]);
  const [qtd, setQtd] = useState(inicial);
  const mudar = (id, delta) => setQtd(q => {
    const p = d.produtos.find(x => x.id === id);
    return { ...q, [id]: Math.max(0, Math.min(p.estoque, (q[id] || 0) + delta)) };
  });
  const c = d.conferencia;
  return <><Heading title={d.caixa.terminal ? `Caixa #${d.caixa.id} · ${d.caixa.terminal}` : `Caixa #${d.caixa.id}`}>{d.caixa.loja} · aberto por {d.caixa.aberto_por} às {hora(d.caixa.aberto_em)} · fundo de troco {moeda(d.caixa.fundo_troco)}</Heading>
    <p className="acoes">{trocar}{d.promocoes?.length > 0 && <span className="tag promo">{d.promocoes.length} promoção(ões) ativa(s)</span>}</p>
    <div className="pdv"><Catalogo produtos={d.produtos} qtd={qtd} mudar={mudar} promocoes={d.promocoes || []} agora={d.agora || {}}/><Cupom d={d} qtd={qtd} mudar={mudar}/></div>
    <div className="two-columns">
      <Panel title="Últimas vendas" action={<span className="tag">{moeda(c.total_vendas)} vendidos</span>}><VendasTabela vendas={d.vendas}/></Panel>
      <div>
        <Panel title="Caixa agora" action={<a className="btn" href="/caixa/fechamento">Fechar caixa</a>}><Conferencia c={c}/></Panel>
        <form className="form-card compact" method="post" action="/caixa/movimentos"><h3>Sangria ou suprimento</h3>
          <Field name="tipo" label="Tipo" options={[['sangria', 'Sangria (retirada da gaveta)'], ['suprimento', 'Suprimento (reforço de troco)']]}/>
          <Field name="valor" label="Valor (R$)" inputMode="decimal" required/><Field name="motivo" label="Motivo" maxLength={200} required/>
          <p><button className="btn sec" type="submit">Lançar</button></p></form>
      </div>
    </div></>;
}

function Pix({ pix }) {
  const [copiado, setCopiado] = useState(false);
  const copiar = async () => { try { await navigator.clipboard.writeText(pix.copia_e_cola); setCopiado(true); } catch { setCopiado(false); } };
  return <div className="detail-card pix"><svg className="qr" viewBox={`0 0 ${pix.qr.tamanho} ${pix.qr.tamanho}`} shapeRendering="crispEdges" role="img" aria-label="QR Code do PIX"><rect width={pix.qr.tamanho} height={pix.qr.tamanho} fill="#fff"/><path fill="#000" d={pix.qr.caminho}/></svg>
    <div><h3>Pague com PIX</h3><p>Recebedor: <strong>{pix.recebedor}</strong> · chave {pix.chave}</p><label htmlFor="copia">PIX copia e cola</label><textarea id="copia" readOnly value={pix.copia_e_cola} rows={4}/><p className="acoes"><button type="button" className="btn sec" onClick={copiar}>{copiado ? 'Copiado!' : 'Copiar código'}</button></p><p className="hint">Confira o valor no app do banco e confirme abaixo quando o PIX cair.</p></div></div>;
}

export function Venda({ dados: d, usuario }) {
  const v = d.venda;
  const linhas = v.itens.map(i => [<>{i.nome}{i.promocao && <small className="promo">{i.promocao}: − {moeda(i.desconto)}</small>}</>, i.quantidade, moeda(i.preco_unitario), moeda(i.total)]);
  linhas.push(['Subtotal', '', '', moeda(v.subtotal)]);
  if (Number(v.desconto_promocoes) > 0) linhas.push(['Promoções', '', '', `− ${moeda(v.desconto_promocoes)}`]);
  linhas.push(['Desconto', '', '', `− ${moeda(v.desconto)}`], [<strong>Total</strong>, '', '', <strong>{moeda(v.total)}</strong>]);
  if (v.recebido) linhas.push(['Recebido', '', '', moeda(v.recebido)], [<strong>Troco</strong>, '', '', <strong>{moeda(v.troco)}</strong>]);
  return <><h2>Venda #{v.id} <Status status={v.status}/></h2>
    <p className="page-description">{dataHora(v.criado_em)} · {v.loja && `${v.loja} · `}{v.forma_nome} · operador {v.operador}{v.cpf_nota && ` · CPF na nota ${v.cpf_nota}`}</p>
    {d.pix && <Pix pix={d.pix}/>}
    <div className="panel cupom-impresso"><Table head={['ITEM', 'QTD.', 'UNITÁRIO', 'TOTAL']} numeric={[1, 2, 3]} rows={linhas}/></div>
    {v.motivo_cancelamento && <p className="alerta">Cancelada por {v.cancelada_por}: {v.motivo_cancelamento}</p>}
    <div className="acoes"><a className="btn sec" href="/caixa">Nova venda</a>
      {d.pix && <form method="post" action={`/caixa/vendas/${v.id}/pix`}><button className="btn" type="submit">Confirmar recebimento do PIX</button></form>}
      {d.pode_cancelar && <form method="post" action={`/caixa/vendas/${v.id}/cancelar`} className="acoes" data-confirm="Cancelar esta venda e devolver o estoque?"><input name="motivo" aria-label="Motivo do cancelamento" placeholder="Motivo do cancelamento"/><button className="btn perigo" type="submit">Cancelar venda</button></form>}
      {!d.pode_cancelar && v.status === 'PAGA' && !admin(usuario) && <span className="usuario">Cancelar venda paga exige um administrador.</span>}
    </div></>;
}

export function CaixaFechamento({ dados: d }) {
  const [contado, setContado] = useState('');
  const c = centavos(contado);
  const esperado = Math.round(Number(d.conferencia.esperado_dinheiro) * 100);
  return <><Heading title={`Fechar caixa #${d.caixa.id}`}>Conte o dinheiro da gaveta e confira com o esperado. O resumo vai por e-mail ao gerente.</Heading>
    {d.pendentes_pix > 0 && <p className="alerta">{d.pendentes_pix} venda(s) PIX pendente(s): confirme ou cancele antes de fechar.</p>}
    <div className="two-columns">
      <Panel title="Conferência"><Conferencia c={d.conferencia}/></Panel>
      <form className="form-card compact" method="post" action="/caixa/fechar" data-confirm="Fechar o caixa agora?">
        <label htmlFor="contado">Dinheiro contado na gaveta (R$)</label><input id="contado" name="contado" inputMode="decimal" required value={contado} onChange={e => setContado(e.target.value)}/>
        {!Number.isNaN(c) && <p className={c - esperado < 0 ? 'alerta' : 'flash'}>{c === esperado ? 'Bateu certinho.' : c > esperado ? `Sobra de ${real(c - esperado)}.` : `Falta de ${real(esperado - c)}.`}</p>}
        <Field name="observacao" label="Observação" maxLength={300}/>
        <p className="acoes"><button className="btn" type="submit" disabled={d.pendentes_pix > 0}>Fechar caixa</button><a className="btn sec" href="/caixa">Voltar</a></p>
      </form>
    </div></>;
}

export function CaixaResumo({ dados: d }) {
  const c = d.caixa;
  return <><Heading title={`Caixa #${c.id}`}>Aberto em {dataHora(c.aberto_em)} por {c.aberto_por}{c.fechado_em ? `; fechado em ${dataHora(c.fechado_em)} por ${c.fechado_por}.` : ' (ainda aberto).'}</Heading>
    {c.observacao && <p className="detail-card">Observação: {c.observacao}</p>}
    <div className="two-columns">
      <Panel title="Conferência"><Conferencia c={d.conferencia}/></Panel>
      <Panel title="Sangrias e suprimentos"><Table head={['TIPO', 'VALOR', 'MOTIVO', 'POR']} numeric={[1]} empty="Nenhum lançamento." rows={d.movimentos.map(m => [m.tipo, moeda(m.valor), m.motivo, m.usuario])}/></Panel>
    </div>
    <Panel title="Vendas do caixa"><VendasTabela vendas={d.vendas}/></Panel>
    <a className="btn sec" href="/caixa">Voltar ao caixa</a></>;
}
