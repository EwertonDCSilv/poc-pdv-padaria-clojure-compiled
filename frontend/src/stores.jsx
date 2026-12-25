import React from 'react';
import { notify } from './router.js';
import { choices, formatCnpj, TIMEZONES } from './labels.js';
import { Field, Form, Heading, Loaded, Panel, Remove, Table, useResource, useSession } from './ui.jsx';

function situation(t) {
  if (!t.active) return <span className="tag CANCELLED">desativado</span>;
  return t.register_open ? <span className="tag PAID">caixa aberto</span> : <span className="tag">livre</span>;
}

function Store({ store: l, reload }) {
  const hours = (l.opens || l.closes) && `${l.opens || '?'}–${l.closes || '?'}`;
  const subtitle = [l.city, `Região ${l.region}`, l.address, hours, l.cnpj && `CNPJ ${formatCnpj(l.cnpj)}`].filter(Boolean).join(' · ');
  return <Panel title={l.name} description={subtitle} action={<span className="tag">{l.terminals.filter(t => t.active).length} terminal(is) ativo(s)</span>}>
    <Table head={['TERMINAL', 'SITUAÇÃO', 'AÇÕES']} empty="Nenhum terminal nesta loja."
      rows={l.terminals.map(t => [t.name, situation(t), t.active ? <Remove action={`/terminals/${t.id}`} label="Desativar" question={`Desativar o terminal ${t.name}?`} onSuccess={() => { notify(`Terminal ${t.name} desativado.`); reload(); }}/> : ''])}/>
    <Form className="actions dashboard-footer" action={`/stores/${l.id}/terminals`} onSuccess={(r, form) => { form.reset(); notify(`Terminal ${r.terminal.name} adicionado.`); reload(); }}>
      <input name="name" aria-label={`Novo terminal em ${l.name}`} placeholder="Novo terminal, ex.: Caixa 2" maxLength={40} required/>
      <button className="btn sec" type="submit">Adicionar terminal</button>
    </Form>
  </Panel>;
}

export function Stores() {
  const { options } = useSession();
  const res = useResource('/stores');
  return <Loaded resource={res}>{d => <><Heading title="Lojas e terminais">Cada terminal é um caixa físico, com gaveta e caixa próprios. Os PDVs escolhem o terminal ao abrir o caixa.</Heading>
    {d.stores.map(l => <Store key={l.id} store={l} reload={res.reload}/>)}
    <Form className="form-card compact" action="/stores" onSuccess={(r, form) => { form.reset(); notify(`Loja ${r.store.name} cadastrada.`); res.reload(); }}><h3>Nova loja</h3>
      <Field name="name" label="Nome" maxLength={80} required/>
      <Field name="cnpj" label="CNPJ (opcional)" inputMode="numeric" placeholder="11.222.333/0001-81" hint="Os dígitos verificadores são conferidos."/>
      <Field name="city" label="Cidade" placeholder="São Paulo" maxLength={80}/>
      <Field name="region" label="Região" placeholder="Sem região" maxLength={60} list="regions" hint="Agrupa as lojas para a gestão regional. Uma região nova é criada aqui."/>
      <datalist id="regions">{d.regions.map(r => <option key={r} value={r}/>)}</datalist>
      <Field name="address" label="Endereço (opcional)" maxLength={160}/>
      <Field name="timezone" label="Fuso horário" fields={{ timezone: 'America/Sao_Paulo' }} options={choices(options.timezones, TIMEZONES)}/>
      <Field name="opens" label="Abre às (opcional)" type="time"/>
      <Field name="closes" label="Fecha às (opcional)" type="time"/>
      <p><button className="btn" type="submit">Cadastrar loja</button></p>
    </Form></>}</Loaded>;
}
