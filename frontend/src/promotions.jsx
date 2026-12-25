import React, { useState } from 'react';
import { notify } from './router.js';
import { choices, dateBr, describePromotion, PROMOTION_KINDS } from './labels.js';
import { Action, Field, Form, Heading, Loaded, Panel, Table, useResource, useSession } from './ui.jsx';

function Situation({ p }) {
  if (!p.active) return <span className="tag CANCELLED">desativada</span>;
  return p.effective_now ? <span className="tag PAID">valendo agora</span> : <span className="tag">fora do horário ou da vigência</span>;
}

function validity(p) {
  if (!p.starts_on && !p.ends_on) return 'sempre';
  return `${p.starts_on ? dateBr(p.starts_on) : '…'} a ${p.ends_on ? dateBr(p.ends_on) : '…'}`;
}

export function Promotions() {
  const res = useResource('/promotions');
  return <Loaded resource={res}>{d => <PromotionsPage d={d} reload={res.reload}/>}</Loaded>;
}

function PromotionsPage({ d, reload }) {
  const { options } = useSession();
  const [kind, setKind] = useState('buy_x_pay_y');
  const products = [['', kind === 'buy_x_pay_y' ? 'Selecione…' : 'Qualquer produto'], ...d.products.map(p => [String(p.id), p.name])];
  return <><Heading title="Promoções">O PDV aplica sozinho a promoção de maior desconto em cada item. As promoções não se acumulam.</Heading>
    <Panel title="Cadastradas" action={<span className="tag">{d.promotions.filter(p => p.active).length} ativa(s)</span>}>
      <Table head={['NOME', 'REGRA', 'VALE PARA', 'VIGÊNCIA', 'SITUAÇÃO', 'AÇÕES']} empty="Nenhuma promoção cadastrada."
        rows={d.promotions.map(p => [p.name, describePromotion(p), p.product || p.category || 'Venda toda', validity(p), <Situation p={p}/>,
          <Action action={`/promotions/${p.id}/active`} method="PUT" body={{ active: String(!p.active) }} className="btn sec" label={p.active ? 'Desativar' : 'Ativar'} onSuccess={() => { notify(p.active ? 'Promoção desativada.' : 'Promoção ativada.'); reload(); }}/>])}/>
    </Panel>
    <Form className="form-card" action="/promotions" onSuccess={(_, form) => { form.reset(); setKind('buy_x_pay_y'); notify('Promoção criada.'); reload(); }}><h3>Nova promoção</h3>
      <Field name="name" label="Nome" maxLength={80} placeholder="Ex.: Pão do fim do dia" required/>
      <fieldset className="payment_methods"><legend>Tipo</legend>{choices(options.promotion_kinds, PROMOTION_KINDS).map(([value, label]) => <label key={value} className={`method ${kind === value ? 'on' : ''}`}><input type="radio" name="kind" value={value} checked={kind === value} onChange={() => setKind(value)}/>{label}</label>)}</fieldset>
      <Field name="product_id" label="Produto" options={products}/>
      {kind === 'buy_x_pay_y' ? <div className="two-columns split">
        <div><Field name="buy" label="Leve" inputMode="numeric" placeholder="3"/></div>
        <div><Field name="pay" label="Pague" inputMode="numeric" placeholder="2"/></div>
      </div> : <>
        <Field name="category" label="Ou uma categoria" options={[['', 'Todas'], ...d.categories.map(c => [c, c])]} hint="Sem produto nem categoria, vale para a venda toda."/>
        <Field name="percent" label="Desconto (%)" inputMode="decimal" placeholder="30"/>
        <div className="two-columns split">
          <div><Field name="start_hour" label="Das (hora)" inputMode="numeric" placeholder="18"/></div>
          <div><Field name="end_hour" label="Até (hora, exclusive)" inputMode="numeric" placeholder="20"/></div>
        </div></>}
      <div className="two-columns split">
        <div><Field name="starts_on" label="Início da vigência" type="date"/></div>
        <div><Field name="ends_on" label="Fim da vigência" type="date"/></div>
      </div>
      <p><button className="btn" type="submit">Criar promoção</button></p>
    </Form></>;
}
