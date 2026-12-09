import React from 'react';

const money = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
const moeda = value => money.format(Number(value));
const admin = user => user?.papel === 'admin';

export function titleOf({ pagina, dados }) {
  switch (pagina) {
    case 'login': return 'Entrar';
    case 'produtos': return 'Produtos';
    case 'produto': return dados.produto.nome;
    case 'produto-form': return dados.id ? 'Editar produto' : 'Novo produto';
    case 'usuarios': return 'Usuários';
    case 'usuario-form': return 'Novo usuário';
    case 'pedidos': return 'Pedidos iFood';
    case 'pedido': return `Pedido #${dados.pedido.codigo}`;
    case 'proibido': return 'Acesso negado';
    default: return 'Não encontrado';
  }
}

function Heading({ title, children }) {
  return <><h2>{title}</h2>{children && <p className="page-description">{children}</p>}</>;
}

function Field({ name, label, fields = {}, errors = {}, options, ...props }) {
  const invalid = Boolean(errors[name]);
  const common = { id: name, name, defaultValue: fields[name] ?? '', 'aria-invalid': invalid, 'aria-describedby': invalid ? `${name}-error` : undefined, ...props };
  return <><label htmlFor={name}>{label}</label>{options ? <select {...common}>{options.map(option => <option key={option} value={option}>{option || 'Selecione…'}</option>)}</select> : <input {...common}/>} {invalid && <div className="erro" id={`${name}-error`}>{errors[name]}</div>}</>;
}

function Remove({ action, label = 'Excluir', question }) {
  return <form method="post" action={action} data-confirm={question}><button className="btn perigo" type="submit">{label}</button></form>;
}

function ProductActions({ product, user, detail = false }) {
  return <div className="acoes">{detail && <a className="btn sec" href="/produtos">Voltar</a>}<a className={`btn ${detail ? '' : 'sec'}`} href={`/produtos/${product.id}/editar`}>Editar</a>{admin(user) && <Remove action={`/produtos/${product.id}/excluir`} question="Excluir este produto?"/>}</div>;
}

function Products({ dados: d, usuario }) {
  const stats = [['Produtos cadastrados', d.resumo.produtos, 'No catálogo da padaria'], ['Unidades em estoque', d.resumo.unidades, 'Prontas para o próximo pedido'], ['Estoque baixo', d.produtos.filter(p => p.estoque_baixo).length, 'Produtos com menos de 10 unidades nesta busca']];
  return <><Heading title="Produtos">Seu catálogo organizado, do forno ao balcão.</Heading><section className="stats" aria-label="Resumo do estoque">{stats.map(([label, value, hint]) => <div className="stat" key={label}><span className="stat-label">{label}</span><strong>{value}</strong><small>{hint}</small></div>)}</section>
    <section className="panel"><div className="panel-heading"><div><h3>Catálogo de produtos</h3><p>Consulte preços e acompanhe seu estoque.</p></div><span className="tag">{d.produtos.length} produtos encontrados</span></div>
      <div className="toolbar"><form method="get" action="/produtos" className="acoes"><input name="q" aria-label="Buscar produto por nome" placeholder="Buscar produto por nome…" defaultValue={d.termo}/><button className="btn sec" type="submit">Buscar</button><a className="btn" href="/produtos/novo">+ Novo produto</a></form></div>
      {d.produtos.length ? <div className="table-scroll"><table><thead><tr><th>PRODUTO</th><th>CATEGORIA</th><th className="num">PREÇO</th><th className="num">ESTOQUE</th><th>AÇÕES</th></tr></thead><tbody>{d.produtos.map(p => <tr key={p.id}><td><a href={`/produtos/${p.id}`}>{p.nome}</a></td><td>{p.categoria}</td><td className="num">{moeda(p.preco)}</td><td className={`num ${p.estoque_baixo ? 'baixo' : ''}`}>{p.estoque}</td><td><ProductActions product={p} user={usuario}/></td></tr>)}</tbody></table></div> : <p className="empty-state">Nenhum produto encontrado. Cadastre um produto ou tente outra busca.</p>}
    </section></>;
}

function Product({ dados: { produto: p }, usuario }) {
  return <><Heading title={p.nome}/><div className="detail-card"><p><strong>Categoria:</strong> {p.categoria}</p><p><strong>Preço:</strong> {moeda(p.preco)}</p><p><strong>Estoque:</strong> {p.estoque} unidades {p.estoque_baixo && <span className="baixo">(baixo)</span>}</p><ProductActions product={p} user={usuario} detail/></div></>;
}

function ProductForm({ dados: d }) {
  return <><Heading title={d.id ? 'Editar produto' : 'Novo produto'}>Mantenha as informações do seu catálogo em dia.</Heading><form className="form-card" method="post" action={d.id ? `/produtos/${d.id}` : '/produtos'}>
    <Field name="nome" label="Nome" fields={d.campos} errors={d.erros} maxLength={120} required/>
    <Field name="categoria" label="Categoria" fields={d.campos} errors={d.erros} options={['', ...d.categorias]} required/>
    <Field name="preco" label="Preço (R$)" fields={d.campos} errors={d.erros} inputMode="decimal" placeholder="4,50"/>
    <Field name="estoque" label="Estoque" fields={d.campos} errors={d.erros} inputMode="numeric" placeholder="0"/>
    <p className="acoes"><button className="btn" type="submit">Salvar</button><a className="btn sec" href="/produtos">Cancelar</a></p></form></>;
}

function Login({ dados: d }) {
  return <><Heading title="Entrar"/>{d.erro && <p className="alerta" role="alert">{d.erro}</p>}<form method="post" action="/login"><input type="hidden" name="proximo" value={d.proximo || '/produtos'}/><Field name="email" label="E-mail" type="email" fields={d} autoComplete="username" required/><Field name="senha" label="Senha" type="password" autoComplete="current-password" required/><p><button className="btn" type="submit">Entrar</button></p></form></>;
}

function Users({ dados: d, usuario }) {
  return <><Heading title="Usuários">As pessoas que fazem sua padaria acontecer.</Heading><section className="panel"><div className="panel-heading"><div><h3>Sua equipe</h3><p>Gerencie as contas e os níveis de acesso.</p></div><a className="btn" href="/usuarios/novo">+ Novo usuário</a></div><div className="table-scroll"><table><thead><tr><th>NOME</th><th>E-MAIL</th><th>PAPEL</th><th>AÇÕES</th></tr></thead><tbody>{d.usuarios.map(u => <tr key={u.id}><td>{u.nome}</td><td>{u.email}</td><td>{u.papel}</td><td>{u.id === usuario.id ? <span className="usuario">você</span> : <Remove action={`/usuarios/${u.id}/excluir`} question="Excluir este usuário?"/>}</td></tr>)}</tbody></table></div></section></>;
}

function UserForm({ dados: d }) {
  return <><Heading title="Novo usuário">Adicione uma pessoa à sua equipe.</Heading><form className="form-card" method="post" action="/usuarios"><Field name="nome" label="Nome" fields={d.campos} errors={d.erros} required/><Field name="email" label="E-mail" type="email" fields={d.campos} errors={d.erros} autoComplete="off" required/><Field name="senha" label="Senha" type="password" errors={d.erros} autoComplete="new-password" required/><Field name="papel" label="Papel" fields={d.campos} errors={d.erros} options={d.papeis}/><p className="acoes"><button className="btn" type="submit">Salvar</button><a className="btn sec" href="/usuarios">Cancelar</a></p></form></>;
}

function Status({ status }) {
  return <span className={`tag ${status}`}>{status}</span>;
}

function Orders({ dados: d }) {
  const counts = Object.fromEntries(d.contagem.map(c => [c.status, c.n]));
  return <><Heading title="Pedidos iFood">Acompanhe cada pedido, da chegada até a entrega.</Heading><section className="panel"><div className="panel-heading"><div><h3>Central de pedidos</h3><p>Filtre por status e abra um pedido para continuar.</p></div><form method="post" action="/pedidos/simular" className="acoes"><button className="btn" type="submit">+ Simular pedido</button><a className="btn sec" href="/pedidos">Atualizar</a></form></div><div className="toolbar"><div className="acoes"><a className={`btn ${d.status ? 'sec' : ''}`} href="/pedidos">Todos</a>{d.status_validos.map(s => <a key={s} className={`btn ${d.status === s ? '' : 'sec'}`} href={`/pedidos?status=${s}`}>{s} ({counts[s] || 0})</a>)}</div></div>
    {d.pedidos.length ? <div className="table-scroll"><table><thead><tr><th>PEDIDO</th><th>CLIENTE</th><th className="num">TOTAL</th><th>STATUS</th><th>RECEBIDO</th></tr></thead><tbody>{d.pedidos.map(p => <tr key={p.id}><td><a href={`/pedidos/${p.id}`}>#{p.codigo}</a></td><td>{p.cliente}</td><td className="num">{moeda(p.total)}</td><td><Status status={p.status}/></td><td>{p.recebido_em_texto}</td></tr>)}</tbody></table></div> : <p className="empty-state">Nenhum pedido por aqui. Novos pedidos aparecerão após o recebimento.</p>}</section></>;
}

function Order({ dados: { pedido: p } }) {
  return <><h2>Pedido #{p.codigo} <Status status={p.status}/></h2><div className="detail-card"><p><strong>Cliente:</strong> {p.cliente}<br/><strong>Entrega:</strong> {p.endereco}<br/><strong>Recebido:</strong> {p.recebido_em_texto}<br/><strong>iFood:</strong> <code>{p.ifood_id}</code></p></div><div className="panel table-scroll"><table><thead><tr><th>Item</th><th className="num">Qtd.</th><th className="num">Unitário</th><th className="num">Total</th></tr></thead><tbody>{p.itens.map((item, i) => <tr key={i}><td>{item.nome}{!item.produto_id && <span className="usuario"> (sem produto)</span>}</td><td className="num">{item.quantidade}</td><td className="num">{moeda(item.preco_unitario)}</td><td className="num">{moeda(item.total)}</td></tr>)}{[['Subtotal', p.subtotal], ['Entrega', p.taxa_entrega], ['Total', p.total]].map(([label, amount]) => <tr key={label}><th colSpan={3}>{label}</th><td className="num">{moeda(amount)}</td></tr>)}</tbody></table></div><div className="acoes"><a className="btn sec" href="/pedidos">Voltar</a>{p.acoes.map(action => <form key={action} method="post" action={`/pedidos/${p.id}/status`} data-confirm={action === 'cancelar' ? 'Cancelar este pedido?' : undefined}><input type="hidden" name="acao" value={action}/><input type="hidden" name="de" value={p.status}/><button type="submit" className={`btn ${action === 'cancelar' ? 'perigo' : ''}`}>{action[0].toUpperCase() + action.slice(1)}</button></form>)}</div></>;
}

export function Page({ page }) {
  const pages = { login: Login, produtos: Products, produto: Product, 'produto-form': ProductForm, usuarios: Users, 'usuario-form': UserForm, pedidos: Orders, pedido: Order };
  const Component = pages[page.pagina];
  const warning = ['status-sem-kafka', 'sem-kafka', 'conflito', 'proprio'].includes(page.dados.msg);
  return <>{page.dados.mensagem && <p role="status" className={warning ? 'alerta' : 'flash'}>{page.dados.mensagem}</p>}{Component ? <Component {...page}/> : <><Heading title={titleOf(page)}/><p>{page.pagina === 'proibido' ? 'Esta ação exige o papel de administrador.' : 'A página que você procurou não foi encontrada.'}</p><a className="btn sec" href="/produtos">Voltar para os produtos</a></>}</>;
}
