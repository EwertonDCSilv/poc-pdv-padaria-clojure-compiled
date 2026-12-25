import React, { useState } from 'react';
import { Field, Heading, Panel, Table } from './ui.jsx';

function Status({ p }) {
  if (!p.active) return <span className="tag CANCELLED">desativada</span>;
  return p.effective_now ? <span className="tag PAID">valendo agora</span> : <span className="tag">fora do horário ou da vigência</span>;
}

function Validity({ p }) {
  if (!p.starts_on && !p.ends_on) return 'always';
  return `${p.starts_on || '…'} a ${p.ends_on || '…'}`;
}

export function Promotions({ data: d }) {
  const [kind, setKind] = useState(d.fields.kind || 'buy_x_pay_y');
  const e = d.errors || {};
  const products = [['', kind === 'buy_x_pay_y' ? 'Selecione…' : 'Qualquer produto'], ...d.products.map(p => [String(p.id), p.name])];
  return <><Heading title="Promoções">O PDV aplica sozinho a promoção de maior desconto em cada item. As promoções não se acumulam.</Heading>
    <Panel title="Cadastradas" action={<span className="tag">{d.promotions.filter(p => p.active).length} ativa(s)</span>}>
      <Table head={['NOME', 'REGRA', 'VALE PARA', 'VIGÊNCIA', 'SITUAÇÃO', 'AÇÕES']} empty="Nenhuma promoção cadastrada."
        rows={d.promotions.map(p => [p.name, p.rule, p.product || p.category || 'Venda toda', <Validity p={p}/>, <Status p={p}/>,
          <form method="post" action={`/promotions/${p.id}/toggle`}><button className="btn sec" type="submit">{p.active ? 'Desativar' : 'Ativar'}</button></form>])}/>
    </Panel>
    <form className="form-card" method="post" action="/promotions"><h3>Nova promoção</h3>
      <Field name="name" label="Nome" fields={d.fields} errors={e} maxLength={80} placeholder="Ex.: Pão do fim do dia" required/>
      <fieldset className="payment_methods"><legend>Tipo</legend>{d.kinds.map(t => <label key={t.value} className={`method ${kind === t.value ? 'on' : ''}`}><input type="radio" name="kind" value={t.value} checked={kind === t.value} onChange={() => setKind(t.value)}/>{t.label}</label>)}</fieldset>
      <Field name="product_id" label="Produto" fields={d.fields} errors={e} options={products}/>
      {kind === 'buy_x_pay_y' ? <div className="two-columns split">
        <div><Field name="buy" label="Leve" fields={d.fields} errors={e} inputMode="numeric" placeholder="3"/></div>
        <div><Field name="pay" label="Pague" fields={d.fields} errors={e} inputMode="numeric" placeholder="2"/></div>
      </div> : <>
        <Field name="category" label="Ou uma categoria" fields={d.fields} errors={e} options={[['', 'Todas'], ...d.categories.map(c => [c, c])]} hint="Sem produto nem categoria, vale para a venda toda."/>
        <Field name="percent" label="Desconto (%)" fields={d.fields} errors={e} inputMode="decimal" placeholder="30"/>
        <div className="two-columns split">
          <div><Field name="start_hour" label="Das (hora)" fields={d.fields} errors={e} inputMode="numeric" placeholder="18"/></div>
          <div><Field name="end_hour" label="Até (hora, exclusive)" fields={d.fields} errors={e} inputMode="numeric" placeholder="20"/></div>
        </div></>}
      <div className="two-columns split">
        <div><Field name="starts_on" label="Início da vigência" type="date" fields={d.fields} errors={e}/></div>
        <div><Field name="ends_on" label="Fim da vigência" type="date" fields={d.fields} errors={e}/></div>
      </div>
      <p><button className="btn" type="submit">Criar promoção</button></p>
    </form></>;
}
