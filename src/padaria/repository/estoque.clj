;; padaria.repository.estoque — livro de movimentos de estoque.
;;
;; O saldo é de cada loja (estoque_lojas, uma linha por produto em cada loja,
;; criada por gatilho). Toda mudança passa por `movimentar!` (ou
;; `baixar-ate-zero!`), que atualiza o saldo da loja e grava o movimento com o
;; saldo resultante, a loja, quem fez e a referência de origem ("venda:12",
;; "pedido:7"). Chame dentro de pg/transacao quando houver mais de um
;; movimento por operação. O estorno soma os movimentos da referência por loja
;; e devolve o saldo líquido à loja de onde saiu, então repetir um estorno não
;; devolve estoque duas vezes.
(ns padaria.repository.estoque
  (:require [padaria.db.postgres :as pg]))

(def tipos-manuais
  "Tipos que o painel permite lançar à mão, com o sinal aplicado."
  {"entrada" 1 "perda" -1 "ajuste" 1})

(defn- registrar!
  [db {:keys [produto-id loja-id quantidade tipo motivo referencia usuario-id]} saldo]
  (pg/executar! db (str "INSERT INTO movimentos_estoque"
                        " (produto_id, loja_id, tipo, quantidade, saldo, motivo, referencia, usuario_id)"
                        " VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS integer), ?, ?, ?)")
                [produto-id loja-id tipo quantidade saldo motivo referencia usuario-id]))

(defn movimentar!
  "Soma `quantidade` (com sinal) ao estoque do produto na loja `:loja-id` e
  registra o movimento. Devolve o saldo novo. Lança ex-info {:kind
  :estoque-insuficiente :produto nome :saldo s} se o saldo ficaria negativo,
  e {:kind :produto-inexistente} se o produto (ou a loja) não existe.
  Quantidade 0 não registra."
  [db {:keys [produto-id loja-id quantidade] :as mov}]
  (let [r (pg/consultar-um db (str "UPDATE estoque_lojas SET estoque = estoque + CAST(? AS integer)"
                                   " WHERE loja_id = ? AND produto_id = ? AND estoque + CAST(? AS integer) >= 0"
                                   " RETURNING estoque")
                           [quantidade loja-id produto-id quantidade])]
    (cond
      (and r (zero? quantidade)) (:estoque r)
      r (do (registrar! db mov (:estoque r)) (:estoque r))
      :else (let [p (pg/consultar-um db (str "SELECT p.nome, e.estoque FROM produtos p"
                                             " JOIN estoque_lojas e ON e.produto_id = p.id AND e.loja_id = ?"
                                             " WHERE p.id = ?")
                                     [loja-id produto-id])]
              (throw (ex-info (if p (str "Estoque insuficiente de " (:nome p)) "Produto inexistente")
                              (if p
                                {:kind :estoque-insuficiente :produto (:nome p) :saldo (:estoque p)}
                                {:kind :produto-inexistente :produto-id produto-id})))))))

(defn baixar-ate-zero!
  "Baixa até `quantidade` unidades sem deixar o saldo negativo (pedido do
  iFood já aceito pela loja `:loja-id`). Registra só o que de fato saiu e
  devolve essa quantidade (0 se o produto não existe ou está zerado)."
  [db {:keys [produto-id loja-id quantidade] :as mov}]
  (let [r (pg/consultar-um db (str "WITH antes AS (SELECT loja_id, produto_id, estoque FROM estoque_lojas"
                                   " WHERE loja_id = ? AND produto_id = ? FOR UPDATE)"
                                   " UPDATE estoque_lojas e SET estoque = e.estoque - LEAST(a.estoque, CAST(? AS integer))"
                                   " FROM antes a WHERE e.loja_id = a.loja_id AND e.produto_id = a.produto_id"
                                   " RETURNING e.estoque AS saldo, a.estoque - e.estoque AS baixado")
                           [loja-id produto-id quantidade])
        baixado (or (:baixado r) 0)]
    (when (pos? baixado)
      (registrar! db (assoc mov :quantidade (- baixado)) (:saldo r)))
    baixado))

(defn estornar!
  "Devolve ao estoque o saldo líquido dos movimentos de `referencia`
  (cancelamento de venda ou pedido), cada produto na loja de onde saiu.
  Idempotente. Devolve o número de saldos estornados."
  [db referencia tipo usuario-id motivo]
  (let [liquidos (pg/consultar db (str "SELECT loja_id, produto_id, SUM(quantidade) AS liquido FROM movimentos_estoque"
                                       " WHERE referencia = ? GROUP BY loja_id, produto_id HAVING SUM(quantidade) < 0"
                                       " ORDER BY loja_id, produto_id")
                               [referencia])]
    (doseq [{:keys [loja_id produto_id liquido]} liquidos]
      (movimentar! db {:produto-id produto_id :loja-id loja_id :quantidade (- liquido) :tipo tipo
                       :motivo motivo :referencia referencia :usuario-id usuario-id}))
    (count liquidos)))

(defn historico
  "Últimos `limite` movimentos do produto na loja, mais recentes primeiro."
  [db produto-id loja-id limite]
  (pg/consultar db (str "SELECT m.id, m.tipo, m.quantidade, m.saldo, m.motivo, m.referencia,"
                        " u.nome AS usuario,"
                        " to_char(m.criado_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS criado_em"
                        " FROM movimentos_estoque m LEFT JOIN usuarios u ON u.id = m.usuario_id"
                        " WHERE m.loja_id = ? AND m.produto_id = ? ORDER BY m.criado_em DESC, m.id DESC LIMIT CAST(? AS integer)")
                [loja-id produto-id limite]))

(defn por-loja
  "Saldo do produto em cada loja, por nome da loja."
  [db produto-id]
  (pg/consultar db (str "SELECT l.id AS loja_id, l.nome AS loja, e.estoque, p.estoque_minimo,"
                        " e.estoque < p.estoque_minimo AS baixo"
                        " FROM estoque_lojas e JOIN lojas l ON l.id = e.loja_id JOIN produtos p ON p.id = e.produto_id"
                        " WHERE e.produto_id = ? ORDER BY lower(l.nome), l.id")
                [produto-id]))

(defn abaixo-do-minimo
  "Saldos abaixo do mínimo do produto, do mais crítico ao menos, com :loja.
  `loja-id` nil olha a rede inteira. Só entram produtos que a loja trabalha,
  isto é, que já tiveram algum movimento nela: uma loja nova, com saldo 0 de
  tudo, não enche a lista de reposição."
  [db loja-id]
  (pg/consultar db (str "SELECT p.id, p.nome, p.categoria, e.estoque, p.estoque_minimo, l.id AS loja_id, l.nome AS loja"
                        " FROM estoque_lojas e JOIN produtos p ON p.id = e.produto_id JOIN lojas l ON l.id = e.loja_id"
                        " WHERE e.estoque < p.estoque_minimo AND (CAST(? AS bigint) IS NULL OR e.loja_id = ?)"
                        " AND EXISTS (SELECT 1 FROM movimentos_estoque m"
                        " WHERE m.loja_id = e.loja_id AND m.produto_id = e.produto_id)"
                        " ORDER BY e.estoque - p.estoque_minimo, p.nome, lower(l.nome)")
                [loja-id loja-id]))
