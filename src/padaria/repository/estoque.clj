;; padaria.repository.estoque — livro de movimentos de estoque.
;;
;; Toda mudança de estoque passa por `movimentar!` (ou `baixar-ate-zero!`), que
;; atualiza produtos.estoque e grava o movimento com o saldo resultante, quem
;; fez e a referência de origem ("venda:12", "pedido:7"). Chame dentro de
;; pg/transacao quando houver mais de um movimento por operação.
;; O estorno soma os movimentos da referência e devolve o saldo líquido, então
;; repetir um estorno não devolve estoque duas vezes.
(ns padaria.repository.estoque
  (:require [padaria.db.postgres :as pg]))

(def tipos-manuais
  "Tipos que o painel permite lançar à mão, com o sinal aplicado."
  {"entrada" 1 "perda" -1 "ajuste" 1})

(defn- registrar!
  [db {:keys [produto-id quantidade tipo motivo referencia usuario-id]} saldo]
  (pg/executar! db (str "INSERT INTO movimentos_estoque"
                        " (produto_id, tipo, quantidade, saldo, motivo, referencia, usuario_id)"
                        " VALUES (?, ?, CAST(? AS integer), CAST(? AS integer), ?, ?, ?)")
                [produto-id tipo quantidade saldo motivo referencia usuario-id]))

(defn movimentar!
  "Soma `quantidade` (com sinal) ao estoque do produto e registra o
  movimento. Devolve o saldo novo. Lança ex-info {:kind :estoque-insuficiente
  :produto nome :saldo s} se o saldo ficaria negativo, e {:kind
  :produto-inexistente} se o produto não existe. Quantidade 0 não registra."
  [db {:keys [produto-id quantidade] :as mov}]
  (let [r (pg/consultar-um db (str "UPDATE produtos SET estoque = estoque + CAST(? AS integer)"
                                   " WHERE id = ? AND estoque + CAST(? AS integer) >= 0"
                                   " RETURNING estoque, nome")
                           [quantidade produto-id quantidade])]
    (cond
      (and r (zero? quantidade)) (:estoque r)
      r (do (registrar! db mov (:estoque r)) (:estoque r))
      :else (let [p (pg/consultar-um db "SELECT nome, estoque FROM produtos WHERE id = ?" [produto-id])]
              (throw (ex-info (if p (str "Estoque insuficiente de " (:nome p)) "Produto inexistente")
                              (if p
                                {:kind :estoque-insuficiente :produto (:nome p) :saldo (:estoque p)}
                                {:kind :produto-inexistente :produto-id produto-id})))))))

(defn baixar-ate-zero!
  "Baixa até `quantidade` unidades sem deixar o saldo negativo (pedido do
  iFood já aceito pela loja). Registra só o que de fato saiu e devolve essa
  quantidade (0 se o produto não existe ou está zerado)."
  [db {:keys [produto-id quantidade] :as mov}]
  (let [r (pg/consultar-um db (str "WITH antes AS (SELECT id, estoque FROM produtos WHERE id = ? FOR UPDATE)"
                                   " UPDATE produtos p SET estoque = p.estoque - LEAST(a.estoque, CAST(? AS integer))"
                                   " FROM antes a WHERE p.id = a.id"
                                   " RETURNING p.estoque AS saldo, a.estoque - p.estoque AS baixado")
                           [produto-id quantidade])
        baixado (or (:baixado r) 0)]
    (when (pos? baixado)
      (registrar! db (assoc mov :quantidade (- baixado)) (:saldo r)))
    baixado))

(defn estornar!
  "Devolve ao estoque o saldo líquido dos movimentos de `referencia`
  (cancelamento de venda ou pedido). Idempotente. Devolve o número de
  produtos estornados."
  [db referencia tipo usuario-id motivo]
  (let [liquidos (pg/consultar db (str "SELECT produto_id, SUM(quantidade) AS liquido FROM movimentos_estoque"
                                       " WHERE referencia = ? GROUP BY produto_id HAVING SUM(quantidade) < 0 ORDER BY produto_id")
                               [referencia])]
    (doseq [{:keys [produto_id liquido]} liquidos]
      (movimentar! db {:produto-id produto_id :quantidade (- liquido) :tipo tipo
                       :motivo motivo :referencia referencia :usuario-id usuario-id}))
    (count liquidos)))

(defn historico
  "Últimos `limite` movimentos do produto, mais recentes primeiro."
  [db produto-id limite]
  (pg/consultar db (str "SELECT m.id, m.tipo, m.quantidade, m.saldo, m.motivo, m.referencia,"
                        " u.nome AS usuario,"
                        " to_char(m.criado_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS criado_em"
                        " FROM movimentos_estoque m LEFT JOIN usuarios u ON u.id = m.usuario_id"
                        " WHERE m.produto_id = ? ORDER BY m.criado_em DESC, m.id DESC LIMIT CAST(? AS integer)")
                [produto-id limite]))

(defn abaixo-do-minimo
  "Produtos com estoque abaixo do mínimo, do mais crítico ao menos."
  [db]
  (pg/consultar db (str "SELECT id, nome, categoria, estoque, estoque_minimo FROM produtos"
                        " WHERE estoque < estoque_minimo ORDER BY estoque - estoque_minimo, nome")
                []))
