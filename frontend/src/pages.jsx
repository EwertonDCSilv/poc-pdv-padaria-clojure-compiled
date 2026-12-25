import React from 'react';
import { admin, dateTimeLabel, Field, Heading, currency, Panel, Remove, Status, statusLabel, Table } from './ui.jsx';
import { Register, ClosedRegister, RegisterClosing, RegisterSummary, RegisterTerminal, Sale } from './register.jsx';
import { Stores } from './stores.jsx';
import { Promotions } from './promotions.jsx';
import { Preorder, PreorderForm, Preorders } from './preorders.jsx';
import { Audit, Account, Dashboard, Reports } from './management.jsx';

const KIND_LABELS = { inbound: 'entrada', loss: 'perda', adjustment: 'ajuste', sale: 'venda', reversal: 'estorno', order: 'pedido', cancellation: 'cancelamento' };
const ROLE_LABELS = { clerk: 'atendente', admin: 'admin' };

export function titleOf({ page, data }) {
  switch (page) {
    case 'login': return 'Entrar';
    case 'products': return 'Produtos';
    case 'product': return data.product.name;
    case 'product-form': return data.id ? 'Editar produto' : 'Novo produto';
    case 'users': return 'Usuários';
    case 'user-form': return 'Novo usuário';
    case 'orders': return 'Pedidos iFood';
    case 'order': return `Pedido #${data.order.code}`;
    case 'dashboard': return 'Painel';
    case 'register': case 'closed-register': return 'Caixa';
    case 'register-terminal': return 'Escolher terminal';
    case 'stores': return 'Lojas';
    case 'promotions': return 'Promoções';
    case 'sale': return `Venda #${data.sale.id}`;
    case 'register-closing': return 'Fechar caixa';
    case 'register-summary': return `Caixa #${data.register.id}`;
    case 'preorders': return 'Encomendas';
    case 'preorder': return `Encomenda #${data.preorder.id}`;
    case 'preorder-form': return 'Nova encomenda';
    case 'reports': return 'Relatórios';
    case 'audit': return 'Auditoria';
    case 'account': return 'Minha conta';
    case 'forbidden': return 'Acesso negado';
    default: return 'Não encontrado';
  }
}

function ProductActions({ product, user, detail = false }) {
  return <div className="actions">{detail && <a className="btn sec" href="/products">Voltar</a>}<a className={`btn ${detail ? '' : 'sec'}`} href={`/products/${product.id}/edit`}>Editar</a>{admin(user) && <Remove action={`/products/${product.id}/delete`} question="Excluir este produto?"/>}</div>;
}

function Products({ data: d, user }) {
  const stats = [['Produtos cadastrados', d.summary.products, 'No catálogo da padaria'], ['Unidades em estoque', d.summary.units, `Na loja ${d.store}`], ['Estoque baixo', d.products.filter(p => p.low_stock).length, 'Produtos com menos de 10 unidades nesta busca']];
  return <><Heading title="Produtos">Seu catálogo organizado, do forno ao balcão.</Heading><section className="stats" aria-label="Resumo do estoque">{stats.map(([label, value, hint]) => <div className="stat" key={label}><span className="stat-label">{label}</span><strong>{value}</strong><small>{hint}</small></div>)}</section>
    <section className="panel"><div className="panel-heading"><div><h3>Catálogo de produtos</h3><p>Consulte preços e acompanhe seu estoque.</p></div><span className="tag">{d.products.length} produtos encontrados</span></div>
      <div className="toolbar"><form method="get" action="/products" className="actions"><input name="q" aria-label="Buscar produto por nome" placeholder="Buscar produto por nome…" defaultValue={d.term}/><button className="btn sec" type="submit">Buscar</button><a className="btn" href="/products/new">+ Novo produto</a></form></div>
      {d.products.length ? <div className="table-scroll"><table><thead><tr><th>PRODUTO</th><th>CATEGORIA</th><th className="num">PREÇO</th><th className="num">ESTOQUE</th><th>AÇÕES</th></tr></thead><tbody>{d.products.map(p => <tr key={p.id}><td><a href={`/products/${p.id}`}>{p.name}</a></td><td>{p.category}</td><td className="num">{currency(p.price)}</td><td className={`num ${p.low_stock ? 'low' : ''}`}>{p.stock}</td><td><ProductActions product={p} user={user}/></td></tr>)}</tbody></table></div> : <p className="empty-state">Nenhum produto encontrado. Cadastre um produto ou tente outra busca.</p>}
    </section></>;
}

function Product({ data: d, user }) {
  const p = d.product;
  const errors = d.error ? { quantity: d.error } : {};
  return <><Heading title={p.name}>{p.category} · {currency(p.price)}</Heading>
    <div className="detail-card"><p><strong>Estoque em {d.store}:</strong> {p.stock} unidades · mínimo {p.minimum_stock} {p.low_stock && <span className="low">(abaixo do mínimo)</span>}</p><ProductActions product={p} user={user} detail/></div>
    <div className="two-columns split">
      <form className="form-card compact" method="post" action={`/products/${p.id}/stock`}><h3>Lançar no estoque</h3>
        <Field name="kind" label="Tipo" fields={d.fields} options={d.movement_kinds.map(t => [t.value, t.label])}/>
        <Field name="quantity" label="Quantidade" fields={d.fields} errors={errors} inputMode="numeric" required hint="No ajuste, use sinal: -3 tira, 5 põe."/>
        <Field name="reason" label="Motivo" fields={d.fields} maxLength={200} required placeholder="Ex.: fornada das 6h"/>
        <p><button className="btn" type="submit">Lançar</button></p></form>
      <Panel title={`Livro de estoque · ${d.store}`} description="Toda entrada e saída desta loja, com quem fez e por quê.">
        <Table head={['QUANDO', 'TIPO', 'QTY.', 'SALDO', 'MOTIVO', 'POR']} numeric={[2, 3]} empty="Nenhum movimento registrado."
          rows={d.movements.map(m => [dateTimeLabel(m.created_at), <span className={`tag mov-${m.kind}`}>{KIND_LABELS[m.kind] || m.kind}</span>, m.quantity > 0 ? `+${m.quantity}` : m.quantity, m.balance, m.reason || m.reference, m.user || '—'])}/>
      </Panel>
    </div>
    {d.stores?.length > 1 && <Panel title="Estoque nas lojas" description="Saldo deste produto em cada loja da rede.">
      <Table head={['LOJA', 'ESTOQUE']} numeric={[1]} rows={d.stores.map(l => [l.store, <span className={l.low ? 'low' : ''}>{l.stock}</span>])}/>
    </Panel>}</>;
}

function ProductForm({ data: d }) {
  return <><Heading title={d.id ? 'Editar produto' : 'Novo produto'}>Mantenha as informações do seu catálogo em dia.</Heading><form className="form-card" method="post" action={d.id ? `/products/${d.id}` : '/products'}>
    <Field name="name" label="Nome" fields={d.fields} errors={d.errors} maxLength={120} required/>
    <Field name="category" label="Categoria" fields={d.fields} errors={d.errors} options={['', ...d.categories]} required/>
    <Field name="price" label="Preço (R$)" fields={d.fields} errors={d.errors} inputMode="decimal" placeholder="4,50"/>
    <Field name="stock" label="Estoque" fields={d.fields} errors={d.errors} inputMode="numeric" placeholder="0" hint={d.id ? 'Alterar aqui registra um ajuste no livro de estoque.' : undefined}/>
    <Field name="minimum_stock" label="Estoque mínimo" fields={d.fields} errors={d.errors} inputMode="numeric" placeholder="10" hint="Abaixo disso o produto entra no alerta de reposição."/>
    <p className="actions"><button className="btn" type="submit">Salvar</button><a className="btn sec" href="/products">Cancelar</a></p></form></>;
}

function Login({ data: d }) {
  return <><Heading title="Entrar"/>{d.error && <p className="alert" role="alert">{d.error}</p>}<form method="post" action="/login"><input type="hidden" name="next" value={d.next || '/dashboard'}/><Field name="email" label="E-mail" type="email" fields={d} autoComplete="username" required/><Field name="password" label="Senha" type="password" autoComplete="current-password" required/><p><button className="btn" type="submit">Entrar</button></p></form></>;
}

function Users({ data: d, user }) {
  return <><Heading title="Usuários">As pessoas que fazem sua padaria acontecer.</Heading><section className="panel"><div className="panel-heading"><div><h3>Sua equipe</h3><p>Gerencie as contas e os níveis de acesso.</p></div><a className="btn" href="/users/new">+ Novo usuário</a></div><div className="table-scroll"><table><thead><tr><th>NOME</th><th>E-MAIL</th><th>PAPEL</th><th>AÇÕES</th></tr></thead><tbody>{d.users.map(u => <tr key={u.id}><td>{u.name}</td><td>{u.email}</td><td>{ROLE_LABELS[u.role] || u.role}</td><td>{u.id === user.id ? <span className="user">você</span> : <Remove action={`/users/${u.id}/delete`} question="Excluir este usuário?"/>}</td></tr>)}</tbody></table></div></section></>;
}

function UserForm({ data: d }) {
  return <><Heading title="Novo usuário">Adicione uma pessoa à sua equipe.</Heading><form className="form-card" method="post" action="/users"><Field name="name" label="Nome" fields={d.fields} errors={d.errors} required/><Field name="email" label="E-mail" type="email" fields={d.fields} errors={d.errors} autoComplete="off" required/><Field name="password" label="Senha" type="password" errors={d.errors} autoComplete="new-password" required/><Field name="role" label="Papel" fields={d.fields} errors={d.errors} options={d.roles}/><p className="actions"><button className="btn" type="submit">Salvar</button><a className="btn sec" href="/users">Cancelar</a></p></form></>;
}

function Orders({ data: d }) {
  const counts = Object.fromEntries(d.count.map(c => [c.status, c.n]));
  return <><Heading title="Pedidos iFood">Acompanhe cada pedido, da chegada até a entrega.</Heading><section className="panel"><div className="panel-heading"><div><h3>Central de pedidos</h3><p>Filtre por status e abra um pedido para continuar.</p></div><form method="post" action="/orders/simulate" className="actions"><button className="btn" type="submit">+ Simular pedido</button><a className="btn sec" href="/orders">Atualizar</a></form></div><div className="toolbar"><div className="actions"><a className={`btn ${d.status ? 'sec' : ''}`} href="/orders">Todos</a>{d.valid_statuses.map(s => <a key={s} className={`btn ${d.status === s ? '' : 'sec'}`} href={`/orders?status=${s}`}>{statusLabel(s, true)} ({counts[s] || 0})</a>)}</div></div>
    {d.orders.length ? <div className="table-scroll"><table><thead><tr><th>PEDIDO</th><th>CLIENTE</th><th className="num">TOTAL</th><th>STATUS</th><th>RECEBIDO</th></tr></thead><tbody>{d.orders.map(p => <tr key={p.id}><td><a href={`/orders/${p.id}`}>#{p.code}</a></td><td>{p.customer}</td><td className="num">{currency(p.total)}</td><td><Status status={p.status} order/></td><td>{p.received_at_text}</td></tr>)}</tbody></table></div> : <p className="empty-state">Nenhum pedido por aqui. Novos pedidos aparecerão após o recebimento.</p>}</section></>;
}

function Order({ data: { order: p } }) {
  return <><h2>Pedido #{p.code} <Status status={p.status} order/></h2><div className="detail-card"><p><strong>Cliente:</strong> {p.customer}<br/><strong>Entrega:</strong> {p.address}<br/><strong>Recebido:</strong> {p.received_at_text}<br/><strong>iFood:</strong> <code>{p.ifood_id}</code></p></div><div className="panel table-scroll"><table><thead><tr><th>Item</th><th className="num">Qtd.</th><th className="num">Unitário</th><th className="num">Total</th></tr></thead><tbody>{p.items.map((item, i) => <tr key={i}><td>{item.name}{!item.product_id && <span className="user"> (sem produto)</span>}</td><td className="num">{item.quantity}</td><td className="num">{currency(item.unit_price)}</td><td className="num">{currency(item.total)}</td></tr>)}{[['Subtotal', p.subtotal], ['Entrega', p.delivery_fee], ['Total', p.total]].map(([label, amount]) => <tr key={label}><th colSpan={3}>{label}</th><td className="num">{currency(amount)}</td></tr>)}</tbody></table></div><div className="actions"><a className="btn sec" href="/orders">Voltar</a>{p.actions.map(action => <form key={action} method="post" action={`/orders/${p.id}/status`} data-confirm={action === 'cancel' ? 'Cancelar este pedido?' : undefined}><input type="hidden" name="action" value={action}/><input type="hidden" name="from" value={p.status}/><button type="submit" className={`btn ${action === 'cancel' ? 'danger' : ''}`}>{action[0].toUpperCase() + action.slice(1)}</button></form>)}</div></>;
}

export function Page({ page }) {
  const pages = { login: Login, products: Products, product: Product, 'product-form': ProductForm, users: Users, 'user-form': UserForm, orders: Orders, order: Order, dashboard: Dashboard, register: Register, 'closed-register': ClosedRegister, sale: Sale, 'register-closing': RegisterClosing, 'register-summary': RegisterSummary, 'register-terminal': RegisterTerminal, stores: Stores, promotions: Promotions, preorders: Preorders, preorder: Preorder, 'preorder-form': PreorderForm, reports: Reports, audit: Audit, account: Account };
  const Component = pages[page.page];
  const warning = page.data.alert || ['no-kafka', 'conflict', 'own'].includes(page.data.msg);
  return <>{page.data.message && <p role="status" className={warning ? 'alert' : 'flash'}>{page.data.message}</p>}{Component ? <Component {...page}/> : <><Heading title={titleOf(page)}/>{!(page.page === 'forbidden' && page.data.message) && <p>{page.page === 'forbidden' ? 'Esta ação exige o papel de administrador.' : 'A página que você procurou não foi encontrada.'}</p>}<a className="btn sec" href="/dashboard">Voltar para o painel</a></>}</>;
}
