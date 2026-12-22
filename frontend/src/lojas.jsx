import React from 'react';
import { Field, Heading, Panel, Remove, Table } from './ui.jsx';

function situacao(t) {
  if (!t.ativo) return <span className="tag CANCELADA">desativado</span>;
  return t.caixa_aberto ? <span className="tag PAGA">caixa aberto</span> : <span className="tag">livre</span>;
}

function Loja({ loja: l }) {
  const horario = (l.abre || l.fecha) && `${l.abre || '?'}–${l.fecha || '?'}`;
  const subtitulo = [l.cidade, `Região ${l.regiao}`, l.endereco, horario, l.cnpj && `CNPJ ${l.cnpj_formatado}`].filter(Boolean).join(' · ');
  return <Panel title={l.nome} description={subtitulo} action={<span className="tag">{l.terminais.filter(t => t.ativo).length} terminal(is) ativo(s)</span>}>
    <Table head={['TERMINAL', 'SITUAÇÃO', 'AÇÕES']} empty="Nenhum terminal nesta loja."
      rows={l.terminais.map(t => [t.nome, situacao(t), t.ativo ? <Remove action={`/terminais/${t.id}/desativar`} label="Desativar" question={`Desativar o terminal ${t.nome}?`}/> : ''])}/>
    <form className="acoes rodape-painel" method="post" action={`/lojas/${l.id}/terminais`}>
      <input name="nome" aria-label={`Novo terminal em ${l.nome}`} placeholder="Novo terminal, ex.: Caixa 2" maxLength={40} required/>
      <button className="btn sec" type="submit">Adicionar terminal</button>
    </form>
  </Panel>;
}

export function Lojas({ dados: d }) {
  return <><Heading title="Lojas e terminais">Cada terminal é um caixa físico, com gaveta e caixa próprios. Os PDVs escolhem o terminal ao abrir o caixa.</Heading>
    {d.lojas.map(l => <Loja key={l.id} loja={l}/>)}
    <form className="form-card compact" method="post" action="/lojas"><h3>Nova loja</h3>
      <Field name="nome" label="Nome" fields={d.campos} errors={d.erros} maxLength={80} required/>
      <Field name="cnpj" label="CNPJ (opcional)" fields={d.campos} errors={d.erros} inputMode="numeric" placeholder="11.222.333/0001-81" hint="Os dígitos verificadores são conferidos."/>
      <Field name="cidade" label="Cidade" fields={d.campos} errors={d.erros} placeholder="São Paulo" maxLength={80}/>
      <Field name="regiao" label="Região" fields={d.campos} errors={d.erros} placeholder="Sem região" maxLength={60} list="regioes" hint="Agrupa as lojas para a gestão regional. Uma região nova é criada aqui."/>
      <datalist id="regioes">{d.regioes.map(r => <option key={r} value={r}/>)}</datalist>
      <Field name="endereco" label="Endereço (opcional)" fields={d.campos} errors={d.erros} maxLength={160}/>
      <Field name="fuso" label="Fuso horário" fields={{ fuso: 'America/Sao_Paulo', ...d.campos }} errors={d.erros} options={d.fusos.map(f => [f.valor, f.rotulo])}/>
      <Field name="abre" label="Abre às (opcional)" fields={d.campos} errors={d.erros} type="time"/>
      <Field name="fecha" label="Fecha às (opcional)" fields={d.campos} errors={d.erros} type="time"/>
      <p><button className="btn" type="submit">Cadastrar loja</button></p>
    </form></>;
}
