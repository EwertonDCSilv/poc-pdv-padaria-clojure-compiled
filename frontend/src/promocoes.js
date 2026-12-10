/**
 * Promotion preview for the PDV, mirroring padaria.model.promocao. The server
 * recomputes every discount when the sale is registered; this only shows the
 * cashier what to expect. Amounts are integer cents.
 */

/** True when promotion `p` is valid on `dia` (YYYY-MM-DD) at `hora` (0-23). */
export function vigente(p, dia, hora) {
  if (p.ativa === false) return false;
  if (p.inicio && dia < p.inicio) return false;
  if (p.fim && dia > p.fim) return false;
  return p.tipo !== 'horario' || (p.hora_inicio <= hora && hora < p.hora_fim);
}

function cobre(p, item) {
  if (p.produto_id) return p.produto_id === item.produto_id;
  if (p.categoria) return p.categoria === item.categoria;
  return p.tipo === 'horario';
}

/** Discount in cents that `p` gives to `item` ({quantidade, preco: cents}). */
export function descontoItem(p, item) {
  if (p.tipo === 'leve_pague') return Math.floor(item.quantidade / p.leve) * (p.leve - p.pague) * item.preco;
  return Math.round((item.quantidade * item.preco * Number(p.percentual)) / 100);
}

/** Each item with `desconto` (cents) and `promocao` (name or null), using the best valid promotion. */
export function aplicar(itens, promocoes, dia, hora) {
  const validas = promocoes.filter(p => vigente(p, dia, hora));
  return itens.map(item => {
    let melhor = null;
    for (const p of validas) {
      if (!cobre(p, item)) continue;
      const desconto = descontoItem(p, item);
      if (desconto > 0 && (!melhor || desconto > melhor.desconto)) melhor = { desconto, promocao: p.nome };
    }
    return { ...item, desconto: melhor?.desconto ?? 0, promocao: melhor?.promocao ?? null };
  });
}

/** Rule text of the valid promotion covering a product, for the catalog badge. */
export function regraDoProduto(produto, promocoes, dia, hora) {
  const item = { produto_id: produto.id, categoria: produto.categoria };
  return promocoes.find(p => vigente(p, dia, hora) && cobre(p, item))?.regra ?? null;
}
