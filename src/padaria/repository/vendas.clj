;; padaria.repository.vendas — vendas de balcão (PDV) e seus itens.
;;
;; `registrar!` grava venda (com loja, CPF e descontos de promoção), itens e a
;; baixa de estoque (referência
;; "venda:<id>"); chame-o dentro de pg/transacao junto com a outbox e a
;; auditoria, para que tudo aconteça ou nada aconteça.
(ns padaria.repository.vendas
  (:require [padaria.db.postgres :as pg]
            [padaria.repository.caixa :as caixas]
            [padaria.repository.estoque :as estoque]))

(def ^:private colunas
  (str "SELECT v.id, v.caixa_id, v.subtotal::text AS subtotal, v.desconto::text AS desconto,"
       " v.total::text AS total, v.forma, v.recebido::text AS recebido, v.troco::text AS troco,"
       " v.status, v.pix_txid, v.motivo_cancelamento, u.nome AS operador, uc.nome AS cancelada_por,"
       " v.desconto_promocoes::text AS desconto_promocoes, v.cpf, v.loja_id, l.nome AS loja,"
       " to_char(v.criado_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS criado_em"
       " FROM vendas v JOIN lojas l ON l.id = v.loja_id LEFT JOIN usuarios u ON u.id = v.usuario_id"
       " LEFT JOIN usuarios uc ON uc.id = v.cancelada_por"))

(defn referencia [id] (str "venda:" id))

(defn registrar!
  "Grava a venda montada por model.venda/montar no `caixa` ({:id :loja_id}) e
  baixa o estoque de cada item. Lança ex-info :estoque-insuficiente (a
  transação do chamador desfaz tudo). Devolve o id."
  [db caixa usuario-id venda txid-fn]
  (when-not (caixas/travar-aberto! db (:id caixa))
    (throw (ex-info "Caixa já fechado" {:kind :caixa-fechado})))
  (let [id (:id (pg/consultar-um
                 db
                 (str "INSERT INTO vendas (caixa_id, loja_id, usuario_id, subtotal, desconto_promocoes, desconto,"
                      " total, forma, recebido, troco, status, cpf) VALUES (?, ?, ?, CAST(? AS numeric),"
                      " CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric), ?, CAST(? AS numeric),"
                      " CAST(? AS numeric), ?, ?) RETURNING id")
                 [(:id caixa) (:loja_id caixa) usuario-id (:subtotal venda) (or (:desconto_promocoes venda) "0")
                  (:desconto venda) (:total venda) (:forma venda) (:recebido venda) (:troco venda) (:status venda)
                  (:cpf venda)]))]
    (when (= "PENDENTE" (:status venda))
      (pg/executar! db "UPDATE vendas SET pix_txid = ? WHERE id = ?" [(txid-fn id) id]))
    (doseq [{:keys [produto_id nome quantidade preco_unitario desconto promocao]} (sort-by :produto_id (:itens venda))]
      (pg/executar! db (str "INSERT INTO venda_itens (venda_id, produto_id, nome, quantidade, preco_unitario,"
                            " desconto, promocao) VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS numeric),"
                            " CAST(? AS numeric), ?)")
                    [id produto_id nome quantidade preco_unitario (or desconto "0") promocao])
      (estoque/movimentar! db {:produto-id produto_id :loja-id (:loja_id caixa)
                               :quantidade (- quantidade) :tipo "venda"
                               :referencia (referencia id) :usuario-id usuario-id}))
    id))

(defn buscar
  "Venda `id` com :itens, ou nil."
  [db id]
  (when-let [v (pg/consultar-um db (str colunas " WHERE v.id = ?") [id])]
    (assoc v :itens (pg/consultar db (str "SELECT produto_id, nome, quantidade, preco_unitario::text AS preco_unitario,"
                                          " desconto::text AS desconto, promocao,"
                                          " (quantidade * preco_unitario)::text AS total"
                                          " FROM venda_itens WHERE venda_id = ? ORDER BY id")
                                  [id]))))

(defn recentes
  "Últimas vendas do caixa, mais recentes primeiro."
  [db caixa-id limite]
  (pg/consultar db (str colunas " WHERE v.caixa_id = ? ORDER BY v.id DESC LIMIT CAST(? AS integer)")
                [caixa-id limite]))

(defn confirmar-pix!
  "PENDENTE -> PAGA. Devolve true se mudou."
  [db id]
  (= 1 (pg/executar! db "UPDATE vendas SET status = 'PAGA' WHERE id = ? AND status = 'PENDENTE'" [id])))

(defn cancelar!
  "Cancela a venda (se ainda não cancelada) e devolve o estoque. Devolve true
  se cancelou."
  [db id usuario-id motivo status-esperado]
  (let [mudou (= 1 (pg/executar! db (str "UPDATE vendas SET status = 'CANCELADA', cancelada_em = now(),"
                                         " cancelada_por = ?, motivo_cancelamento = ?"
                                         " WHERE id = ? AND status = ? AND status <> 'CANCELADA'")
                                 [usuario-id motivo id status-esperado]))]
    (when mudou
      (estoque/estornar! db (referencia id) "estorno" usuario-id (str "cancelamento da venda #" id)))
    mudou))
