import React from 'react';
import { Field, Heading, Panel, Remove, Table } from './ui.jsx';

function status(t) {
  if (!t.active) return <span className="tag CANCELLED">desativado</span>;
  return t.register_open ? <span className="tag PAID">caixa aberto</span> : <span className="tag">livre</span>;
}

function Store({ store: l }) {
  const hours = (l.opens || l.closes) && `${l.opens || '?'}–${l.closes || '?'}`;
  const subtitle = [l.city, `Região ${l.region}`, l.address, hours, l.cnpj && `CNPJ ${l.cnpj_formatted}`].filter(Boolean).join(' · ');
  return <Panel title={l.name} description={subtitle} action={<span className="tag">{l.terminals.filter(t => t.active).length} terminal(is) ativo(s)</span>}>
    <Table head={['TERMINAL', 'SITUAÇÃO', 'AÇÕES']} empty="Nenhum terminal nesta loja."
      rows={l.terminals.map(t => [t.name, status(t), t.active ? <Remove action={`/terminals/${t.id}/deactivate`} label="Desativar" question={`Desativar o terminal ${t.name}?`}/> : ''])}/>
    <form className="actions dashboard-footer" method="post" action={`/stores/${l.id}/terminals`}>
      <input name="name" aria-label={`Novo terminal em ${l.name}`} placeholder="Novo terminal, ex.: Caixa 2" maxLength={40} required/>
      <button className="btn sec" type="submit">Adicionar terminal</button>
    </form>
  </Panel>;
}

export function Stores({ data: d }) {
  return <><Heading title="Lojas e terminais">Cada terminal é um caixa físico, com gaveta e caixa próprios. Os PDVs escolhem o terminal ao abrir o caixa.</Heading>
    {d.stores.map(l => <Store key={l.id} store={l}/>)}
    <form className="form-card compact" method="post" action="/stores"><h3>Nova loja</h3>
      <Field name="name" label="Nome" fields={d.fields} errors={d.errors} maxLength={80} required/>
      <Field name="cnpj" label="CNPJ (optional)" fields={d.fields} errors={d.errors} inputMode="numeric" placeholder="11.222.333/0001-81" hint="Os dígitos verificadores são conferidos."/>
      <Field name="city" label="Cidade" fields={d.fields} errors={d.errors} placeholder="São Paulo" maxLength={80}/>
      <Field name="region" label="Região" fields={d.fields} errors={d.errors} placeholder="Sem região" maxLength={60} list="regions" hint="Agrupa as lojas para a gestão regional. Uma região nova é criada aqui."/>
      <datalist id="regions">{d.regions.map(r => <option key={r} value={r}/>)}</datalist>
      <Field name="address" label="Endereço (opcional)" fields={d.fields} errors={d.errors} maxLength={160}/>
      <Field name="timezone" label="Fuso horário" fields={{ timezone: 'America/Sao_Paulo', ...d.fields }} errors={d.errors} options={d.timezones.map(f => [f.value, f.label])}/>
      <Field name="opens" label="Abre às (opcional)" fields={d.fields} errors={d.errors} type="time"/>
      <Field name="closes" label="Fecha às (opcional)" fields={d.fields} errors={d.errors} type="time"/>
      <p><button className="btn" type="submit">Cadastrar loja</button></p>
    </form></>;
}
