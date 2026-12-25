import React, { useMemo, useState } from 'react';
import { cents, discountCents } from './money.js';
import { applyPromotions, productRule } from './promotions.js';
import { admin, dateTimeLabel, Field, Heading, hour, currency, Panel, Status, Table } from './ui.jsx';

const MOVEMENT_LABELS = { withdrawal: 'sangria', deposit: 'suprimento' };

const real = cents => currency(cents / 100);
const METHODS = { cash: 'Dinheiro', debit: 'Débito', credit: 'Crédito', pix: 'PIX' };


function Reconciliation({ c }) {
  const rows = [['Fundo de troco', currency(c.cash_float)], ...c.payment_methods.map(f => [`${f.label} (${f.n})`, currency(f.total)]), ['Suprimentos', currency(c.deposits)], ['Sangrias', `− ${currency(c.withdrawals)}`], [<strong>Dinheiro esperado na gaveta</strong>, <strong>{currency(c.expected_cash)}</strong>]];
  if (c.counted_cash) rows.push(['Dinheiro contado', currency(c.counted_cash)], ['Diferença', <span className={Number(c.difference) < 0 ? 'low' : ''}>{currency(c.difference)}</span>]);
  return <Table head={['ITEM', 'VALOR']} numeric={[1]} rows={rows}/>;
}

function SalesTable({ sales, empty = 'Nenhuma venda neste caixa ainda.' }) {
  return <Table head={['VENDA', 'HORA', 'FORMA', 'TOTAL', 'STATUS']} numeric={[3]} empty={empty}
    rows={sales.map(v => [<a href={`/register/sales/${v.id}`}>#{v.id}</a>, hour(v.created_at), METHODS[v.method] || v.method, currency(v.total), <Status status={v.status}/>])}/>;
}

export function RegisterTerminal({ data: d }) {
  const stores = [...new Set(d.terminals.map(t => t.store))];
  return <><Heading title="Em qual terminal você está?">Cada terminal é um caixa físico, com gaveta e caixa próprios. A escolha fica na sua sessão.</Heading>
    {!d.terminals.length && <p className="empty-state">Nenhum terminal ativo. Um administrador cadastra terminais em Lojas.</p>}
    {stores.map(store => <Panel key={store} title={store}><div className="product-grid">{d.terminals.filter(t => t.store === store).map(t =>
      <form key={t.id} method="post" action="/register/terminal"><input type="hidden" name="terminal_id" value={t.id}/>
        <button type="submit" className={`product-card ${d.current === t.id ? 'on' : ''}`}><span className="product-name">{t.name}</span><small>{t.register_open ? 'caixa aberto' : 'caixa fechado'}</small>{d.current === t.id && <span className="badge">✓</span>}</button></form>)}</div></Panel>)}</>;
}

const switchTerminal = <a className="btn sec" href="/register/terminal">Trocar terminal</a>;

export function ClosedRegister({ data: d }) {
  return <><Heading title="Caixa fechado">{d.terminal && `${d.terminal.store} · ${d.terminal.name}. `}Abra o caixa com o fundo de troco para começar a vender no balcão.</Heading>
    <p className="actions">{switchTerminal}</p>
    <form className="form-card compact" method="post" action="/register/open"><Field name="cash_float" label="Fundo de troco (R$)" fields={{ cash_float: '100,00' }} inputMode="decimal" required/><p><button className="btn" type="submit">Abrir caixa</button></p></form>
    <Panel title="Últimos fechamentos" description="Esperado × contado em dinheiro.">
      <Table head={['CAIXA', 'ABERTO', 'FECHADO', 'ESPERADO', 'CONTADO']} numeric={[3, 4]} empty="Nenhum caixa fechado ainda."
        rows={d.history.map(c => [<a href={`/register/${c.id}`}>#{c.id}</a>, `${dateTimeLabel(c.opened_at)} · ${c.opened_by}`, `${dateTimeLabel(c.closed_at)} · ${c.closed_by}`, currency(c.expected_cash), currency(c.counted_cash)])}/>
    </Panel></>;
}

function Catalog({ products, qty, change, promotions, now }) {
  const [search, setSearch] = useState('');
  const [category, setCategory] = useState('');
  const categories = [...new Set(products.map(p => p.category))];
  const term = search.trim().toLowerCase();
  const visible = products.filter(p => (!category || p.category === category) && (!term || p.name.toLowerCase().includes(term)));
  return <section className="panel pos-catalog">
    <div className="toolbar"><div className="actions"><input type="search" aria-label="Buscar produto" placeholder="Buscar produto…" value={search} onChange={e => setSearch(e.target.value)}/>
      <div className="chips">{['', ...categories].map(c => <button type="button" key={c || 'all'} className={`chip ${category === c ? 'on' : ''}`} aria-pressed={category === c} onClick={() => setCategory(c)}>{c || 'Todas'}</button>)}</div></div></div>
    <div className="product-grid">{visible.map(p => {
      const sold_out = p.stock <= (qty[p.id] || 0);
      return <button type="button" key={p.id} className="product-card" disabled={sold_out} onClick={() => change(p.id, 1)} aria-label={`Adicionar ${p.name}`}>
        <span className="product-name">{p.name}</span><span className="product-price">{currency(p.price)}</span>
        {productRule(p, promotions, now.day, now.hour) && <span className="tag promo">{productRule(p, promotions, now.day, now.hour)}</span>}
        <small className={p.stock < p.minimum_stock ? 'low' : ''}>{p.stock > 0 ? `${p.stock - (qty[p.id] || 0)} disponíveis` : 'sem estoque'}</small>
        {qty[p.id] > 0 && <span className="badge">{qty[p.id]}</span>}</button>;
    })}{!visible.length && <p className="empty-state">Nenhum produto encontrado.</p>}</div>
  </section>;
}

function Receipt({ d, qty, change }) {
  const [method, setMethod] = useState(d.fields.method || 'cash');
  const [discount, setDiscount] = useState(d.fields.discount || '');
  const [received, setReceived] = useState(d.fields.received || '');
  const items = applyPromotions(d.products.filter(p => qty[p.id] > 0).map(p => ({ ...p, product_id: p.id, quantity: qty[p.id], price: Math.round(Number(p.price) * 100) })), d.promotions || [], d.now?.day, d.now?.hour);
  const subtotal = items.reduce((s, i) => s + i.price * i.quantity, 0);
  const promo = items.reduce((s, i) => s + i.discount, 0);
  const net = subtotal - promo;
  const total = Math.max(0, net - discountCents(discount, net));
  const rec = cents(received);
  const change_due = method === 'cash' && !Number.isNaN(rec) ? rec - total : null;
  const e = d.errors || {};
  return <form className="panel receipt" method="post" action="/register/sales">
    <div className="panel-heading"><div><h3>Venda atual</h3><p>{items.length ? `${items.length} ${items.length === 1 ? 'item' : 'itens'}` : 'Toque nos produtos para adicionar.'}</p></div></div>
    {e.items && <p className="alert" role="alert">{e.items}</p>}
    <ul className="receipt-items">{items.map(p => <li key={p.id}><input type="hidden" name={`q_${p.id}`} value={qty[p.id]}/>
      <span className="receipt-name">{p.name}<small>{real(p.price)} un.</small>{p.promotion && <small className="promo">{p.promotion}: − {real(p.discount)}</small>}</span>
      <span className="stepper"><button type="button" className="icon-button" aria-label={`Menos ${p.name}`} onClick={() => change(p.id, -1)}>−</button><span aria-live="polite">{qty[p.id]}</span><button type="button" className="icon-button" aria-label={`Mais ${p.name}`} disabled={qty[p.id] >= p.stock} onClick={() => change(p.id, 1)}>+</button></span>
      <span className="num">{real(p.price * p.quantity)}</span></li>)}</ul>
    <div className="receipt-body">
      <label htmlFor="discount">Desconto</label><input id="discount" name="discount" placeholder="2,00 ou 10%" value={discount} onChange={ev => setDiscount(ev.target.value)} aria-invalid={Boolean(e.discount)}/>{e.discount && <div className="error">{e.discount}</div>}
      <fieldset className="payment_methods"><legend>Pagamento</legend>{d.payment_methods.map(f => <label key={f.value} className={`method ${method === f.value ? 'on' : ''}`}><input type="radio" name="method" value={f.value} checked={method === f.value} onChange={() => setMethod(f.value)}/>{f.label}</label>)}</fieldset>{e.method && <div className="error">{e.method}</div>}
      <label htmlFor="cpf">CPF na nota (opcional)</label><input id="cpf" name="cpf" inputMode="numeric" placeholder="000.000.000-00" defaultValue={d.fields.cpf || ''} aria-invalid={Boolean(e.cpf)}/>{e.cpf && <div className="error">{e.cpf}</div>}
      {method === 'cash' && <><label htmlFor="received">Recebido em dinheiro</label><input id="received" name="received" inputMode="decimal" placeholder="Vazio = valor exato" value={received} onChange={ev => setReceived(ev.target.value)} aria-invalid={Boolean(e.received)}/>{e.received && <div className="error">{e.received}</div>}</>}
      <dl className="totals"><dt>Subtotal</dt><dd>{real(subtotal)}</dd>{promo > 0 && <><dt>Promoções</dt><dd>− {real(promo)}</dd></>}<dt>Desconto</dt><dd>− {real(net - total)}</dd><dt className="total">Total</dt><dd className="total">{real(total)}</dd>{change_due !== null && <><dt>Troco</dt><dd className={change_due < 0 ? 'low' : ''}>{change_due < 0 ? 'falta ' + real(-change_due) : real(change_due)}</dd></>}</dl>
      <button className="btn btn-large" type="submit" disabled={!items.length}>{method === 'pix' ? 'Gerar cobrança PIX' : 'Registrar venda'}</button>
    </div>
  </form>;
}

export function Register({ data: d }) {
  const initial = useMemo(() => Object.fromEntries(d.products.map(p => [p.id, Math.min(Number(d.fields[`q_${p.id}`]) || 0, p.stock)])), [d]);
  const [qty, setQty] = useState(initial);
  const change = (id, delta) => setQty(q => {
    const p = d.products.find(x => x.id === id);
    return { ...q, [id]: Math.max(0, Math.min(p.stock, (q[id] || 0) + delta)) };
  });
  const c = d.reconciliation;
  return <><Heading title={d.register.terminal ? `Caixa #${d.register.id} · ${d.register.terminal}` : `Caixa #${d.register.id}`}>{d.register.store} · aberto por {d.register.opened_by} às {hour(d.register.opened_at)} · fundo de troco {currency(d.register.change_float)}</Heading>
    <p className="actions">{switchTerminal}{d.promotions?.length > 0 && <span className="tag promo">{d.promotions.length} promoção(ões) ativa(s)</span>}</p>
    <div className="pdv"><Catalog products={d.products} qty={qty} change={change} promotions={d.promotions || []} now={d.now || {}}/><Receipt d={d} qty={qty} change={change}/></div>
    <div className="two-columns">
      <Panel title="Últimas vendas" action={<span className="tag">{currency(c.total_sales)} vendidos</span>}><SalesTable sales={d.sales}/></Panel>
      <div>
        <Panel title="Caixa agora" action={<a className="btn" href="/register/closing">Fechar caixa</a>}><Reconciliation c={c}/></Panel>
        <form className="form-card compact" method="post" action="/register/movements"><h3>Sangria ou suprimento</h3>
          <Field name="kind" label="Tipo" options={[['withdrawal', 'Sangria (retirada da gaveta)'], ['deposit', 'Suprimento (reforço de troco)']]}/>
          <Field name="value" label="Valor (R$)" inputMode="decimal" required/><Field name="reason" label="Motivo" maxLength={200} required/>
          <p><button className="btn sec" type="submit">Lançar</button></p></form>
      </div>
    </div></>;
}

function Pix({ pix }) {
  const [copied, setCopied] = useState(false);
  const copy = async () => { try { await navigator.clipboard.writeText(pix.copy_paste); setCopied(true); } catch { setCopied(false); } };
  return <div className="detail-card pix"><svg className="qr" viewBox={`0 0 ${pix.qr.size} ${pix.qr.size}`} shapeRendering="crispEdges" role="img" aria-label="QR Code do PIX"><rect width={pix.qr.size} height={pix.qr.size} fill="#fff"/><path fill="#000" d={pix.qr.path}/></svg>
    <div><h3>Pague com PIX</h3><p>Recebedor: <strong>{pix.receiver}</strong> · chave {pix.key}</p><label htmlFor="copy">PIX copia e cola</label><textarea id="copy" readOnly value={pix.copy_paste} rows={4}/><p className="actions"><button type="button" className="btn sec" onClick={copy}>{copied ? 'Copiado!' : 'Copiar código'}</button></p><p className="hint">Confira o valor no app do banco e confirme abaixo quando o PIX cair.</p></div></div>;
}

export function Sale({ data: d, user }) {
  const v = d.sale;
  const lines = v.items.map(i => [<>{i.name}{i.promotion && <small className="promo">{i.promotion}: − {currency(i.discount)}</small>}</>, i.quantity, currency(i.unit_price), currency(i.total)]);
  lines.push(['Subtotal', '', '', currency(v.subtotal)]);
  if (Number(v.promotion_discount) > 0) lines.push(['Promoções', '', '', `− ${currency(v.promotion_discount)}`]);
  lines.push(['Desconto', '', '', `− ${currency(v.discount)}`], [<strong>Total</strong>, '', '', <strong>{currency(v.total)}</strong>]);
  if (v.received) lines.push(['Recebido', '', '', currency(v.received)], [<strong>Troco</strong>, '', '', <strong>{currency(v.change_due)}</strong>]);
  return <><h2>Venda #{v.id} <Status status={v.status}/></h2>
    <p className="page-description">{dateTimeLabel(v.created_at)} · {v.store && `${v.store} · `}{v.method_name} · operador {v.operator}{v.receipt_cpf && ` · CPF na nota ${v.receipt_cpf}`}</p>
    {d.pix && <Pix pix={d.pix}/>}
    <div className="panel printed-receipt"><Table head={['ITEM', 'QTY.', 'UNITÁRIO', 'TOTAL']} numeric={[1, 2, 3]} rows={lines}/></div>
    {v.cancellation_reason && <p className="alert">Cancelada por {v.cancelled_by}: {v.cancellation_reason}</p>}
    <div className="actions"><a className="btn sec" href="/register">Nova venda</a>
      {d.pix && <form method="post" action={`/register/sales/${v.id}/pix`}><button className="btn" type="submit">Confirmar recebimento do PIX</button></form>}
      {d.can_cancel && <form method="post" action={`/register/sales/${v.id}/cancel`} className="actions" data-confirm="Cancelar esta venda e devolver o estoque?"><input name="reason" aria-label="Motivo do cancelamento" placeholder="Motivo do cancelamento"/><button className="btn danger" type="submit">Cancelar venda</button></form>}
      {!d.can_cancel && v.status === 'PAID' && !admin(user) && <span className="user">Cancelar venda paga exige um administrador.</span>}
    </div></>;
}

export function RegisterClosing({ data: d }) {
  const [counted, setCounted] = useState('');
  const c = cents(counted);
  const expected = Math.round(Number(d.reconciliation.expected_cash) * 100);
  return <><Heading title={`Fechar caixa #${d.register.id}`}>Conte o dinheiro da gaveta e confira com o esperado. O resumo vai por e-mail ao gerente.</Heading>
    {d.pending_pix > 0 && <p className="alert">{d.pending_pix} venda(s) PIX pendente(s): confirme ou cancele antes de fechar.</p>}
    <div className="two-columns">
      <Panel title="Conferência"><Reconciliation c={d.reconciliation}/></Panel>
      <form className="form-card compact" method="post" action="/register/close" data-confirm="Fechar o caixa agora?">
        <label htmlFor="counted">Dinheiro contado na gaveta (R$)</label><input id="counted" name="counted" inputMode="decimal" required value={counted} onChange={e => setCounted(e.target.value)}/>
        {!Number.isNaN(c) && <p className={c - expected < 0 ? 'alert' : 'flash'}>{c === expected ? 'Bateu certinho.' : c > expected ? `Sobra de ${real(c - expected)}.` : `Falta de ${real(expected - c)}.`}</p>}
        <Field name="note" label="Observação" maxLength={300}/>
        <p className="actions"><button className="btn" type="submit" disabled={d.pending_pix > 0}>Fechar caixa</button><a className="btn sec" href="/register">Voltar</a></p>
      </form>
    </div></>;
}

export function RegisterSummary({ data: d }) {
  const c = d.register;
  return <><Heading title={`Caixa #${c.id}`}>Aberto em {dateTimeLabel(c.opened_at)} por {c.opened_by}{c.closed_at ? `; fechado em ${dateTimeLabel(c.closed_at)} por ${c.closed_by}.` : ' (ainda aberto).'}</Heading>
    {c.note && <p className="detail-card">Observação: {c.note}</p>}
    <div className="two-columns">
      <Panel title="Conferência"><Reconciliation c={d.reconciliation}/></Panel>
      <Panel title="Sangrias e suprimentos"><Table head={['TIPO', 'VALOR', 'MOTIVO', 'POR']} numeric={[1]} empty="Nenhum lançamento." rows={d.movements.map(m => [MOVEMENT_LABELS[m.kind] || m.kind, currency(m.value), m.reason, m.user])}/></Panel>
    </div>
    <Panel title="Vendas do caixa"><SalesTable sales={d.sales}/></Panel>
    <a className="btn sec" href="/register">Voltar ao caixa</a></>;
}
