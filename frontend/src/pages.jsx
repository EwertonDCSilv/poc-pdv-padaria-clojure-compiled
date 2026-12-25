import React from 'react';
import { setCsrfToken } from './api.js';
import { Link, navigate, notify, queryString, useLocation } from './router.js';
import { choices, LEDGER_KINDS, MOVEMENT_KINDS, ORDER_ACTIONS, ROLES, statusLabel } from './labels.js';
import { Action, admin, currency, dateTimeLabel, decimalField, Field, Form, Heading, Loaded, Panel, Remove, SearchForm, Status, Table, useResource, useSession, useTitle } from './ui.jsx';

// ------------------------------------------------------------ login

export function Login() {
  // O App leva ao destino (?next=) quando a sessão aparece.
  const { setSession } = useSession();
  return <><Heading title="Entrar"/>
    <Form action="/session" onSuccess={data => { setCsrfToken(data.csrf_token); setSession(data); }}>
      <Field name="email" label="E-mail" type="email" autoComplete="username" required/>
      <Field name="password" label="Senha" type="password" autoComplete="current-password" required/>
      <p><button className="btn" type="submit">Entrar</button></p>
    </Form></>;
}

// ------------------------------------------------------------ produtos

function ProductActions({ product, detail = false, onDeleted }) {
  const { user } = useSession();
  return <div className="actions">{detail && <Link className="btn sec" to="/products">Voltar</Link>}<Link className={`btn ${detail ? '' : 'sec'}`} to={`/products/${product.id}/edit`}>Editar</Link>{admin(user) && <Remove action={`/products/${product.id}`} question="Excluir este produto?" onSuccess={onDeleted}/>}</div>;
}

export function Products() {
  const { search } = useLocation();
  const term = new URLSearchParams(search).get('q') ?? '';
  const res = useResource(`/products${queryString({ q: term })}`);
  return <Loaded resource={res}>{d => {
    const stats = [['Produtos cadastrados', d.summary.products, 'No catálogo da padaria'], ['Unidades em estoque', d.summary.units, `Na loja ${d.store}`], ['Estoque baixo', d.products.filter(p => p.low_stock).length, 'Produtos abaixo do estoque mínimo nesta busca']];
    const deleted = () => { notify('Produto excluído.'); res.reload(); };
    return <><Heading title="Produtos">Seu catálogo organizado, do forno ao balcão.</Heading><section className="stats" aria-label="Resumo do estoque">{stats.map(([label, value, hint]) => <div className="stat" key={label}><span className="stat-label">{label}</span><strong>{value}</strong><small>{hint}</small></div>)}</section>
      <section className="panel"><div className="panel-heading"><div><h3>Catálogo de produtos</h3><p>Consulte preços e acompanhe seu estoque.</p></div><span className="tag">{d.products.length} produtos encontrados</span></div>
        <div className="toolbar"><SearchForm to="/products"><input name="q" aria-label="Buscar produto por nome" placeholder="Buscar produto por nome…" defaultValue={term}/><button className="btn sec" type="submit">Buscar</button><Link className="btn" to="/products/new">+ Novo produto</Link></SearchForm></div>
        {d.products.length ? <div className="table-scroll"><table><thead><tr><th>PRODUTO</th><th>CATEGORIA</th><th className="num">PREÇO</th><th className="num">ESTOQUE</th><th>AÇÕES</th></tr></thead><tbody>{d.products.map(p => <tr key={p.id}><td><Link to={`/products/${p.id}`}>{p.name}</Link></td><td>{p.category}</td><td className="num">{currency(p.price)}</td><td className={`num ${p.low_stock ? 'low' : ''}`}>{p.stock}</td><td><ProductActions product={p} onDeleted={deleted}/></td></tr>)}</tbody></table></div> : <p className="empty-state">Nenhum produto encontrado. Cadastre um produto ou tente outra busca.</p>}
      </section></>;
  }}</Loaded>;
}

export function Product({ params }) {
  const { options } = useSession();
  const res = useResource(`/products/${params.id}`);
  return <Loaded resource={res}>{d => {
    const p = d.product;
    return <><Heading title={p.name}>{p.category} · {currency(p.price)}</Heading>
      <div className="detail-card"><p><strong>Estoque em {d.store}:</strong> {p.stock} unidades · mínimo {p.minimum_stock} {p.low_stock && <span className="low">(abaixo do mínimo)</span>}</p><ProductActions product={p} detail onDeleted={() => navigate('/products', { flash: { text: 'Produto excluído.', kind: 'ok' } })}/></div>
      <div className="two-columns split">
        <Form className="form-card compact" action={`/products/${p.id}/movements`} onSuccess={(_, form) => { form.reset(); notify('Lançamento registrado no livro de estoque.'); res.reload(); }}><h3>Lançar no estoque</h3>
          <Field name="kind" label="Tipo" options={choices(options.movement_kinds, MOVEMENT_KINDS)}/>
          <Field name="quantity" label="Quantidade" inputMode="numeric" required hint="No ajuste, use sinal: -3 tira, 5 põe."/>
          <Field name="reason" label="Motivo" maxLength={200} required placeholder="Ex.: fornada das 6h"/>
          <p><button className="btn" type="submit">Lançar</button></p></Form>
        <Panel title={`Livro de estoque · ${d.store}`} description="Toda entrada e saída desta loja, com quem fez e por quê.">
          <Table head={['QUANDO', 'TIPO', 'QTD.', 'SALDO', 'MOTIVO', 'POR']} numeric={[2, 3]} empty="Nenhum movimento registrado."
            rows={d.movements.map(m => [dateTimeLabel(m.created_at), <span className={`tag mov-${m.kind}`}>{LEDGER_KINDS[m.kind] || m.kind}</span>, m.quantity > 0 ? `+${m.quantity}` : m.quantity, m.balance, m.reason || m.reference, m.user || '—'])}/>
        </Panel>
      </div>
      {d.stores?.length > 1 && <Panel title="Estoque nas lojas" description="Saldo deste produto em cada loja da rede.">
        <Table head={['LOJA', 'ESTOQUE']} numeric={[1]} rows={d.stores.map(l => [l.store, <span className={l.low ? 'low' : ''}>{l.stock}</span>])}/>
      </Panel>}</>;
  }}</Loaded>;
}

function ProductFields({ product, onSuccess }) {
  const { options } = useSession();
  const fields = product
    ? { ...product, price: decimalField(product.price) }
    : { stock: '0', minimum_stock: options.default_minimum_stock };
  return <Form className="form-card" action={product ? `/products/${product.id}` : '/products'} method={product ? 'PUT' : 'POST'} onSuccess={onSuccess}>
    <Field name="name" label="Nome" fields={fields} maxLength={120} required/>
    <Field name="category" label="Categoria" fields={fields} options={['', ...(options.categories ?? [])]} required/>
    <Field name="price" label="Preço (R$)" fields={fields} inputMode="decimal" placeholder="4,50"/>
    <Field name="stock" label="Estoque" fields={fields} inputMode="numeric" placeholder="0" hint={product ? 'Alterar aqui registra um ajuste no livro de estoque.' : undefined}/>
    <Field name="minimum_stock" label="Estoque mínimo" fields={fields} inputMode="numeric" placeholder="10" hint="Abaixo disso o produto entra no alerta de reposição."/>
    <p className="actions"><button className="btn" type="submit">Salvar</button><Link className="btn sec" to={product ? `/products/${product.id}` : '/products'}>Cancelar</Link></p></Form>;
}

export function ProductNew() {
  return <><Heading title="Novo produto">Mantenha as informações do seu catálogo em dia.</Heading>
    <ProductFields onSuccess={d => navigate(`/products/${d.product.id}`, { flash: { text: 'Produto cadastrado.', kind: 'ok' } })}/></>;
}

export function ProductEdit({ params }) {
  const res = useResource(`/products/${params.id}`);
  return <Loaded resource={res}>{d => <><Heading title="Editar produto">{d.product.name}</Heading>
    <ProductFields product={d.product} onSuccess={() => navigate(`/products/${d.product.id}`, { flash: { text: 'Produto atualizado.', kind: 'ok' } })}/></>}</Loaded>;
}

// ------------------------------------------------------------ usuários

export function Users() {
  const { user } = useSession();
  const res = useResource('/users');
  return <Loaded resource={res}>{d => <><Heading title="Usuários">As pessoas que fazem sua padaria acontecer.</Heading><section className="panel"><div className="panel-heading"><div><h3>Sua equipe</h3><p>Gerencie as contas e os níveis de acesso.</p></div><Link className="btn" to="/users/new">+ Novo usuário</Link></div><div className="table-scroll"><table><thead><tr><th>NOME</th><th>E-MAIL</th><th>PAPEL</th><th>AÇÕES</th></tr></thead><tbody>{d.users.map(u => <tr key={u.id}><td>{u.name}</td><td>{u.email}</td><td>{ROLES[u.role] || u.role}</td><td>{u.id === user.id ? <span className="user">você</span> : <Remove action={`/users/${u.id}`} question="Excluir este usuário?" onSuccess={() => { notify('Usuário excluído.'); res.reload(); }}/>}</td></tr>)}</tbody></table></div></section></>}</Loaded>;
}

export function UserNew() {
  const { options } = useSession();
  return <><Heading title="Novo usuário">Adicione uma pessoa à sua equipe.</Heading>
    <Form className="form-card" action="/users" onSuccess={() => navigate('/users', { flash: { text: 'Usuário cadastrado.', kind: 'ok' } })}>
      <Field name="name" label="Nome" required/><Field name="email" label="E-mail" type="email" autoComplete="off" required/><Field name="password" label="Senha" type="password" autoComplete="new-password" required/><Field name="role" label="Papel" fields={{ role: 'clerk' }} options={choices(options.roles, ROLES)}/>
      <p className="actions"><button className="btn" type="submit">Salvar</button><Link className="btn sec" to="/users">Cancelar</Link></p></Form></>;
}

// ------------------------------------------------------------ pedidos do iFood

export function Orders() {
  const { search } = useLocation();
  const status = new URLSearchParams(search).get('status') ?? '';
  const res = useResource(`/orders${queryString({ status })}`, { poll: 5000 });
  return <Loaded resource={res}>{d => <><Heading title="Pedidos iFood">Acompanhe cada pedido, da chegada até a entrega.</Heading><section className="panel"><div className="panel-heading"><div><h3>Central de pedidos</h3><p>Filtre por status e abra um pedido para continuar. A lista se atualiza sozinha.</p></div>
    <div className="actions"><Action action="/orders/simulations" label="+ Simular pedido" onSuccess={() => { notify('Pedido simulado publicado no Kafka; ele aparece aqui em instantes.'); setTimeout(res.reload, 1500); }}/><button type="button" className="btn sec" onClick={res.reload}>Atualizar</button></div></div>
    <div className="toolbar"><div className="actions"><Link className={`btn ${d.status ? 'sec' : ''}`} to="/orders">Todos</Link>{d.statuses.map(s => <Link key={s} className={`btn ${d.status === s ? '' : 'sec'}`} to={`/orders?status=${s}`}>{statusLabel(s, true)} ({d.counts[s] || 0})</Link>)}</div></div>
    {d.orders.length ? <div className="table-scroll"><table><thead><tr><th>PEDIDO</th><th>CLIENTE</th><th className="num">TOTAL</th><th>STATUS</th><th>RECEBIDO</th></tr></thead><tbody>{d.orders.map(p => <tr key={p.id}><td><Link to={`/orders/${p.id}`}>#{p.code}</Link></td><td>{p.customer}</td><td className="num">{currency(p.total)}</td><td><Status status={p.status} order/></td><td>{dateTimeLabel(p.received_at)}</td></tr>)}</tbody></table></div> : <p className="empty-state">Nenhum pedido por aqui. Novos pedidos aparecerão após o recebimento.</p>}</section></>}</Loaded>;
}

export function Order({ params }) {
  const res = useResource(`/orders/${params.id}`);
  return <Loaded resource={res}>{({ order: p }) => <OrderDetail p={p} reload={res.reload}/>}</Loaded>;
}

function OrderDetail({ p, reload }) {
  useTitle(`Pedido #${p.code}`);
  return <><h2>Pedido #{p.code} <Status status={p.status} order/></h2><div className="detail-card"><p><strong>Cliente:</strong> {p.customer}<br/><strong>Entrega:</strong> {p.address}<br/><strong>Recebido:</strong> {dateTimeLabel(p.received_at)}<br/><strong>iFood:</strong> <code>{p.ifood_id}</code></p></div><div className="panel table-scroll"><table><thead><tr><th>Item</th><th className="num">Qtd.</th><th className="num">Unitário</th><th className="num">Total</th></tr></thead><tbody>{p.items.map((item, i) => <tr key={i}><td>{item.name}{!item.product_id && <span className="user"> (sem produto)</span>}</td><td className="num">{item.quantity}</td><td className="num">{currency(item.unit_price)}</td><td className="num">{currency(item.total)}</td></tr>)}{[['Subtotal', p.subtotal], ['Entrega', p.delivery_fee], ['Total', p.total]].map(([label, amount]) => <tr key={label}><th colSpan={3}>{label}</th><td className="num">{currency(amount)}</td></tr>)}</tbody></table></div>
    <div className="actions"><Link className="btn sec" to="/orders">Voltar</Link>{p.actions.map(action => <Action key={action} action={`/orders/${p.id}/transitions`} body={{ action, from: p.status }} confirm={action === 'cancel' ? 'Cancelar este pedido?' : undefined} className={`btn ${action === 'cancel' ? 'danger' : ''}`} label={ORDER_ACTIONS[action] || action} onSuccess={() => { notify('Status do pedido atualizado.'); reload(); }}/>)}</div></>;
}
