import React, { useEffect, useState } from 'react';
import { api } from './api.js';
import { cents, discountCents } from './money.js';
import { applyPromotions, productRule } from './promotions.js';
import { Link, navigate, notify } from './router.js';
import { CASH_MOVEMENTS, PAYMENT_METHODS } from './labels.js';
import { Action, admin, currency, dateTimeLabel, Field, FieldError, Form, Heading, hour, Loaded, Panel, Status, Table, useResource, useSession, useTitle } from './ui.jsx';

const real = value => currency(value / 100);
const flash = text => ({ flash: { text, kind: 'ok' } });

function Reconciliation({ c }) {
  const rows = [['Fundo de troco', currency(c.cash_float)], ...c.payment_methods.map(f => [`${PAYMENT_METHODS[f.method] || f.label} (${f.n})`, currency(f.total)]), ['Suprimentos', currency(c.deposits)], ['Sangrias', `− ${currency(c.withdrawals)}`], [<strong>Dinheiro esperado na gaveta</strong>, <strong>{currency(c.expected_cash)}</strong>]];
  if (c.counted_cash) rows.push(['Dinheiro contado', currency(c.counted_cash)], ['Diferença', <span className={Number(c.difference) < 0 ? 'low' : ''}>{currency(c.difference)}</span>]);
  return <Table head={['ITEM', 'VALOR']} numeric={[1]} rows={rows}/>;
}

function SalesTable({ sales, empty = 'Nenhuma venda neste caixa ainda.' }) {
  return <Table head={['VENDA', 'HORA', 'FORMA', 'TOTAL', 'STATUS']} numeric={[3]} empty={empty}
    rows={sales.map(v => [<Link to={`/sales/${v.id}`}>#{v.id}</Link>, hour(v.created_at), PAYMENT_METHODS[v.method] || v.method, currency(v.total), <Status status={v.status}/>])}/>;
}

const switchTerminal = <Link className="btn sec" to="/register/terminal">Trocar terminal</Link>;

// ------------------------------------------------------------ terminal

export function RegisterTerminal() {
  const { setSession } = useSession();
  const res = useResource('/terminals');
  async function choose(id) {
    try {
      const r = await api('/session/terminal', { method: 'PUT', body: { terminal_id: String(id) } });
      setSession(r.data);
      navigate('/register', flash(`Terminal escolhido: ${r.data.user.store} · ${r.data.user.terminal}.`));
    } catch (err) { notify(err.message, 'alert'); }
  }
  return <Loaded resource={res}>{d => {
    const stores = [...new Set(d.terminals.map(t => t.store))];
    return <><Heading title="Em qual terminal você está?">Cada terminal é um caixa físico, com gaveta e caixa próprios. A escolha fica na sua sessão.</Heading>
      {!d.terminals.length && <p className="empty-state">Nenhum terminal ativo. Um administrador cadastra terminais em Lojas.</p>}
      {stores.map(store => <Panel key={store} title={store}><div className="product-grid">{d.terminals.filter(t => t.store === store).map(t =>
        <button key={t.id} type="button" onClick={() => choose(t.id)} className={`product-card ${d.current === t.id ? 'on' : ''}`}><span className="product-name">{t.name}</span><small>{t.register_open ? 'caixa aberto' : 'caixa fechado'}</small>{d.current === t.id && <span className="badge">✓</span>}</button>)}</div></Panel>)}</>;
  }}</Loaded>;
}

// ------------------------------------------------------------ caixa

export function Register() {
  const res = useResource('/register');
  const terminalRequired = res.error?.code === 'terminal-required';
  useEffect(() => { if (terminalRequired) navigate('/register/terminal', { replace: true }); }, [terminalRequired]);
  if (terminalRequired) return null;
  return <Loaded resource={res}>{d => d.register ? <Pos d={d} reload={res.reload}/> : <ClosedRegister d={d} reload={res.reload}/>}</Loaded>;
}

function ClosedRegister({ d, reload }) {
  return <><Heading title="Caixa fechado">{d.terminal && `${d.terminal.store} · ${d.terminal.name}. `}Abra o caixa com o fundo de troco para começar a vender no balcão.</Heading>
    <p className="actions">{switchTerminal}</p>
    <Form className="form-card compact" action="/register" onSuccess={() => { notify('Caixa aberto. Boas vendas!'); reload(); }}><Field name="cash_float" label="Fundo de troco (R$)" fields={{ cash_float: '100,00' }} inputMode="decimal" required/><p><button className="btn" type="submit">Abrir caixa</button></p></Form>
    <Panel title="Últimos fechamentos" description="Esperado × contado em dinheiro.">
      <Table head={['CAIXA', 'ABERTO', 'FECHADO', 'ESPERADO', 'CONTADO']} numeric={[3, 4]} empty="Nenhum caixa fechado ainda."
        rows={d.history.map(c => [<Link to={`/registers/${c.id}`}>#{c.id}</Link>, `${dateTimeLabel(c.opened_at)} · ${c.opened_by}`, `${dateTimeLabel(c.closed_at)} · ${c.closed_by}`, currency(c.expected_cash), currency(c.counted_cash)])}/>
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
      const soldOut = p.stock <= (qty[p.id] || 0);
      const rule = productRule(p, promotions, now.day, now.hour);
      return <button type="button" key={p.id} className="product-card" disabled={soldOut} onClick={() => change(p.id, 1)} aria-label={`Adicionar ${p.name}`}>
        <span className="product-name">{p.name}</span><span className="product-price">{currency(p.price)}</span>
        {rule && <span className="tag promo">{rule}</span>}
        <small className={p.stock < p.minimum_stock ? 'low' : ''}>{p.stock > 0 ? `${p.stock - (qty[p.id] || 0)} disponíveis` : 'sem estoque'}</small>
        {qty[p.id] > 0 && <span className="badge">{qty[p.id]}</span>}</button>;
    })}{!visible.length && <p className="empty-state">Nenhum produto encontrado.</p>}</div>
  </section>;
}

function Receipt({ d, qty, change }) {
  const { options } = useSession();
  const [method, setMethod] = useState('cash');
  const [discount, setDiscount] = useState('');
  const [received, setReceived] = useState('');
  const items = applyPromotions(d.products.filter(p => qty[p.id] > 0).map(p => ({ ...p, product_id: p.id, quantity: qty[p.id], price: Math.round(Number(p.price) * 100) })), d.promotions || [], d.now?.day, d.now?.hour);
  const subtotal = items.reduce((s, i) => s + i.price * i.quantity, 0);
  const promo = items.reduce((s, i) => s + i.discount, 0);
  const net = subtotal - promo;
  const total = Math.max(0, net - discountCents(discount, net));
  const rec = cents(received);
  const changeDue = method === 'cash' && !Number.isNaN(rec) ? rec - total : null;
  const body = fields => ({
    discount: fields.discount ?? '', method: fields.method ?? '', received: fields.received ?? '', cpf: fields.cpf ?? '',
    items: items.map(i => ({ product_id: String(i.id), quantity: String(i.quantity) })),
  });
  return <Form className="panel receipt" action="/register/sales" body={body} onSuccess={r => navigate(`/sales/${r.sale.id}`, flash(r.sale.status === 'PENDING' ? 'Venda registrada: aguardando o PIX.' : 'Venda registrada.'))}>
    <div className="panel-heading"><div><h3>Venda atual</h3><p>{items.length ? `${items.length} ${items.length === 1 ? 'item' : 'itens'}` : 'Toque nos produtos para adicionar.'}</p></div></div>
    <ul className="receipt-items">{items.map(p => <li key={p.id}>
      <span className="receipt-name">{p.name}<small>{real(p.price)} un.</small>{p.promotion && <small className="promo">{p.promotion}: − {real(p.discount)}</small>}</span>
      <span className="stepper"><button type="button" className="icon-button" aria-label={`Menos ${p.name}`} onClick={() => change(p.id, -1)}>−</button><span aria-live="polite">{qty[p.id]}</span><button type="button" className="icon-button" aria-label={`Mais ${p.name}`} disabled={qty[p.id] >= p.stock} onClick={() => change(p.id, 1)}>+</button></span>
      <span className="num">{real(p.price * p.quantity)}</span></li>)}</ul>
    <div className="receipt-body">
      <label htmlFor="discount">Desconto</label><input id="discount" name="discount" placeholder="2,00 ou 10%" value={discount} onChange={ev => setDiscount(ev.target.value)}/><FieldError name="discount"/>
      <fieldset className="payment_methods"><legend>Pagamento</legend>{(options.payment_methods ?? []).map(f => <label key={f} className={`method ${method === f ? 'on' : ''}`}><input type="radio" name="method" value={f} checked={method === f} onChange={() => setMethod(f)}/>{PAYMENT_METHODS[f] || f}</label>)}</fieldset><FieldError name="method"/>
      <Field name="cpf" label="CPF na nota (opcional)" inputMode="numeric" placeholder="000.000.000-00"/>
      {method === 'cash' && <><label htmlFor="received">Recebido em dinheiro</label><input id="received" name="received" inputMode="decimal" placeholder="Vazio = valor exato" value={received} onChange={ev => setReceived(ev.target.value)}/><FieldError name="received"/></>}
      <dl className="totals"><dt>Subtotal</dt><dd>{real(subtotal)}</dd>{promo > 0 && <><dt>Promoções</dt><dd>− {real(promo)}</dd></>}<dt>Desconto</dt><dd>− {real(net - total)}</dd><dt className="total">Total</dt><dd className="total">{real(total)}</dd>{changeDue !== null && <><dt>Troco</dt><dd className={changeDue < 0 ? 'low' : ''}>{changeDue < 0 ? 'falta ' + real(-changeDue) : real(changeDue)}</dd></>}</dl>
      <button className="btn btn-large" type="submit" disabled={!items.length}>{method === 'pix' ? 'Gerar cobrança PIX' : 'Registrar venda'}</button>
    </div>
  </Form>;
}

function Pos({ d, reload }) {
  const [qty, setQty] = useState({});
  const change = (id, delta) => setQty(q => {
    const p = d.products.find(x => x.id === id);
    return { ...q, [id]: Math.max(0, Math.min(p.stock, (q[id] || 0) + delta)) };
  });
  const c = d.reconciliation;
  const title = d.register.terminal ? `Caixa #${d.register.id} · ${d.register.terminal}` : `Caixa #${d.register.id}`;
  return <><Heading title={title}>{d.register.store} · aberto por {d.register.opened_by} às {hour(d.register.opened_at)} · fundo de troco {currency(d.register.change_float)}</Heading>
    <p className="actions">{switchTerminal}{d.promotions?.length > 0 && <span className="tag promo">{d.promotions.length} promoção(ões) ativa(s)</span>}</p>
    <div className="pdv"><Catalog products={d.products} qty={qty} change={change} promotions={d.promotions || []} now={d.now || {}}/><Receipt d={d} qty={qty} change={change}/></div>
    <div className="two-columns">
      <Panel title="Últimas vendas" action={<span className="tag">{currency(c.total_sales)} vendidos</span>}><SalesTable sales={d.sales}/></Panel>
      <div>
        <Panel title="Caixa agora" action={<Link className="btn" to="/register/closing">Fechar caixa</Link>}><Reconciliation c={c}/></Panel>
        <Form className="form-card compact" action="/register/movements" onSuccess={(r, form) => { form.reset(); notify(r.movement.kind === 'withdrawal' ? 'Sangria lançada.' : 'Suprimento lançado.'); reload(); }}><h3>Sangria ou suprimento</h3>
          <Field name="kind" label="Tipo" options={[['withdrawal', 'Sangria (retirada da gaveta)'], ['deposit', 'Suprimento (reforço de troco)']]}/>
          <Field name="value" label="Valor (R$)" inputMode="decimal" required/><Field name="reason" label="Motivo" maxLength={200} required/>
          <p><button className="btn sec" type="submit">Lançar</button></p></Form>
      </div>
    </div></>;
}

// ------------------------------------------------------------ venda

function Pix({ pix }) {
  const [copied, setCopied] = useState(false);
  const copy = async () => { try { await navigator.clipboard.writeText(pix.copy_paste); setCopied(true); } catch { setCopied(false); } };
  return <div className="detail-card pix"><svg className="qr" viewBox={`0 0 ${pix.qr.size} ${pix.qr.size}`} shapeRendering="crispEdges" role="img" aria-label="QR Code do PIX"><rect width={pix.qr.size} height={pix.qr.size} fill="#fff"/><path fill="#000" d={pix.qr.path}/></svg>
    <div><h3>Pague com PIX</h3><p>Recebedor: <strong>{pix.receiver}</strong> · chave {pix.key}</p><label htmlFor="copy">PIX copia e cola</label><textarea id="copy" readOnly value={pix.copy_paste} rows={4}/><p className="actions"><button type="button" className="btn sec" onClick={copy}>{copied ? 'Copiado!' : 'Copiar código'}</button></p><p className="hint">Confira o valor no app do banco e confirme abaixo quando o PIX cair.</p></div></div>;
}

export function Sale({ params }) {
  const res = useResource(`/sales/${params.id}`);
  return <Loaded resource={res}>{d => <SaleDetail d={d} reload={res.reload}/>}</Loaded>;
}

function SaleDetail({ d, reload }) {
  const { user } = useSession();
  const v = d.sale;
  useTitle(`Venda #${v.id}`);
  const lines = v.items.map(i => [<>{i.name}{i.promotion && <small className="promo">{i.promotion}: − {currency(i.discount)}</small>}</>, i.quantity, currency(i.unit_price), currency(i.total)]);
  lines.push(['Subtotal', '', '', currency(v.subtotal)]);
  if (Number(v.promotion_discount) > 0) lines.push(['Promoções', '', '', `− ${currency(v.promotion_discount)}`]);
  lines.push(['Desconto', '', '', `− ${currency(v.discount)}`], [<strong>Total</strong>, '', '', <strong>{currency(v.total)}</strong>]);
  if (v.received) lines.push(['Recebido', '', '', currency(v.received)], [<strong>Troco</strong>, '', '', <strong>{currency(v.change_due)}</strong>]);
  return <><h2>Venda #{v.id} <Status status={v.status}/></h2>
    <p className="page-description">{dateTimeLabel(v.created_at)} · {v.store && `${v.store} · `}{PAYMENT_METHODS[v.method] || v.method} · operador {v.operator}{v.receipt_cpf && ` · CPF na nota ${v.receipt_cpf}`}</p>
    {d.pix && <Pix pix={d.pix}/>}
    <div className="panel printed-receipt"><Table head={['ITEM', 'QTD.', 'UNITÁRIO', 'TOTAL']} numeric={[1, 2, 3]} rows={lines}/></div>
    {v.cancellation_reason && <p className="alert">Cancelada por {v.cancelled_by}: {v.cancellation_reason}</p>}
    <div className="actions"><Link className="btn sec" to="/register">Nova venda</Link>
      {d.pix && <Action action={`/sales/${v.id}/pix-confirmation`} label="Confirmar recebimento do PIX" onSuccess={() => { notify('PIX confirmado: venda paga.'); reload(); }}/>}
      {d.can_cancel && <Form action={`/sales/${v.id}/cancellation`} className="actions" confirm="Cancelar esta venda e devolver o estoque?" onSuccess={() => { notify('Venda cancelada; o estoque voltou.'); reload(); }}><input name="reason" aria-label="Motivo do cancelamento" placeholder="Motivo do cancelamento"/><button className="btn danger" type="submit">Cancelar venda</button></Form>}
      {!d.can_cancel && v.status === 'PAID' && !admin(user) && <span className="user">Cancelar venda paga exige um administrador.</span>}
    </div></>;
}

// ------------------------------------------------------------ fechamento e resumo

export function RegisterClosing() {
  const res = useResource('/register/closing');
  const [counted, setCounted] = useState('');
  if (res.error?.code === 'no-register') return <><Heading title="Fechar caixa"/><p className="empty-state">Nenhum caixa aberto neste terminal.</p><Link className="btn sec" to="/register">Voltar ao caixa</Link></>;
  return <Loaded resource={res}>{d => {
    const c = cents(counted);
    const expected = Math.round(Number(d.reconciliation.expected_cash) * 100);
    return <><Heading title={`Fechar caixa #${d.register.id}`}>Conte o dinheiro da gaveta e confira com o esperado. O resumo vai por e-mail ao gerente.</Heading>
      {d.pending_pix > 0 && <p className="alert">{d.pending_pix} venda(s) PIX pendente(s): confirme ou cancele antes de fechar.</p>}
      <div className="two-columns">
        <Panel title="Conferência"><Reconciliation c={d.reconciliation}/></Panel>
        <Form className="form-card compact" action="/register/closing" confirm="Fechar o caixa agora?" onSuccess={r => navigate(`/registers/${r.register.id}`, flash('Caixa fechado. O resumo foi enviado ao gerente.'))}>
          <label htmlFor="counted">Dinheiro contado na gaveta (R$)</label><input id="counted" name="counted" inputMode="decimal" required value={counted} onChange={e => setCounted(e.target.value)}/><FieldError name="counted"/>
          {!Number.isNaN(c) && <p className={c - expected < 0 ? 'alert' : 'flash'}>{c === expected ? 'Bateu certinho.' : c > expected ? `Sobra de ${real(c - expected)}.` : `Falta de ${real(expected - c)}.`}</p>}
          <Field name="note" label="Observação" maxLength={300}/>
          <p className="actions"><button className="btn" type="submit" disabled={d.pending_pix > 0}>Fechar caixa</button><Link className="btn sec" to="/register">Voltar</Link></p>
        </Form>
      </div></>;
  }}</Loaded>;
}

export function RegisterSummary({ params }) {
  const res = useResource(`/registers/${params.id}`);
  return <Loaded resource={res}>{d => {
    const c = d.register;
    return <><Heading title={`Caixa #${c.id}`}>Aberto em {dateTimeLabel(c.opened_at)} por {c.opened_by}{c.closed_at ? `; fechado em ${dateTimeLabel(c.closed_at)} por ${c.closed_by}.` : ' (ainda aberto).'}</Heading>
      {c.note && <p className="detail-card">Observação: {c.note}</p>}
      <div className="two-columns">
        <Panel title="Conferência"><Reconciliation c={d.reconciliation}/></Panel>
        <Panel title="Sangrias e suprimentos"><Table head={['TIPO', 'VALOR', 'MOTIVO', 'POR']} numeric={[1]} empty="Nenhum lançamento." rows={d.movements.map(m => [CASH_MOVEMENTS[m.kind] || m.kind, currency(m.value), m.reason, m.user])}/></Panel>
      </div>
      <Panel title="Vendas do caixa"><SalesTable sales={d.sales}/></Panel>
      <Link className="btn sec" to="/register">Voltar ao caixa</Link></>;
  }}</Loaded>;
}
