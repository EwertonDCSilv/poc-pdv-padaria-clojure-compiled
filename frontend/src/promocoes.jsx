import React, { useState } from 'react';
import { Field, Heading, Panel, Table } from './ui.jsx';

function Situacao({ p }) {
  if (!p.ativa) return <span className="tag CANCELADA">desativada</span>;
  return p.vigente_agora ? <span className="tag PAGA">valendo agora</span> : <span className="tag">fora do horário ou da vigência</span>;
}

function Vigencia({ p }) {
  if (!p.inicio && !p.fim) return 'sempre';
  return `${p.inicio || '…'} a ${p.fim || '…'}`;
}

export function Promocoes({ dados: d }) {
  const [tipo, setTipo] = useState(d.campos.tipo || 'leve_pague');
  const e = d.erros || {};
  const produtos = [['', tipo === 'leve_pague' ? 'Selecione…' : 'Qualquer produto'], ...d.produtos.map(p => [String(p.id), p.nome])];
  return <><Heading title="Promoções">O PDV aplica sozinho a promoção de maior desconto em cada item. As promoções não se acumulam.</Heading>
    <Panel title="Cadastradas" action={<span className="tag">{d.promocoes.filter(p => p.ativa).length} ativa(s)</span>}>
      <Table head={['NOME', 'REGRA', 'VALE PARA', 'VIGÊNCIA', 'SITUAÇÃO', 'AÇÕES']} empty="Nenhuma promoção cadastrada."
        rows={d.promocoes.map(p => [p.nome, p.regra, p.produto || p.categoria || 'Venda toda', <Vigencia p={p}/>, <Situacao p={p}/>,
          <form method="post" action={`/promocoes/${p.id}/alternar`}><button className="btn sec" type="submit">{p.ativa ? 'Desativar' : 'Ativar'}</button></form>])}/>
    </Panel>
    <form className="form-card" method="post" action="/promocoes"><h3>Nova promoção</h3>
      <Field name="nome" label="Nome" fields={d.campos} errors={e} maxLength={80} placeholder="Ex.: Pão do fim do dia" required/>
      <fieldset className="formas"><legend>Tipo</legend>{d.tipos.map(t => <label key={t.valor} className={`forma ${tipo === t.valor ? 'on' : ''}`}><input type="radio" name="tipo" value={t.valor} checked={tipo === t.valor} onChange={() => setTipo(t.valor)}/>{t.rotulo}</label>)}</fieldset>
      <Field name="produto_id" label="Produto" fields={d.campos} errors={e} options={produtos}/>
      {tipo === 'leve_pague' ? <div className="two-columns split">
        <div><Field name="leve" label="Leve" fields={d.campos} errors={e} inputMode="numeric" placeholder="3"/></div>
        <div><Field name="pague" label="Pague" fields={d.campos} errors={e} inputMode="numeric" placeholder="2"/></div>
      </div> : <>
        <Field name="categoria" label="Ou uma categoria" fields={d.campos} errors={e} options={[['', 'Todas'], ...d.categorias.map(c => [c, c])]} hint="Sem produto nem categoria, vale para a venda toda."/>
        <Field name="percentual" label="Desconto (%)" fields={d.campos} errors={e} inputMode="decimal" placeholder="30"/>
        <div className="two-columns split">
          <div><Field name="hora_inicio" label="Das (hora)" fields={d.campos} errors={e} inputMode="numeric" placeholder="18"/></div>
          <div><Field name="hora_fim" label="Até (hora, exclusive)" fields={d.campos} errors={e} inputMode="numeric" placeholder="20"/></div>
        </div></>}
      <div className="two-columns split">
        <div><Field name="inicio" label="Início da vigência" type="date" fields={d.campos} errors={e}/></div>
        <div><Field name="fim" label="Fim da vigência" type="date" fields={d.campos} errors={e}/></div>
      </div>
      <p><button className="btn" type="submit">Criar promoção</button></p>
    </form></>;
}
