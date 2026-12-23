;; bakery.repository.stock — livro de movimentos de estoque.
;;
;; O saldo é de cada loja (store_stock, uma linha por produto em cada loja,
;; criada por gatilho). Toda mudança passa por `move!` (ou
;; `decrease-to-zero!`), que atualiza o saldo da loja e grava o movimento com o
;; saldo resultante, a loja, quem fez e a referência de origem ("venda:12",
;; "pedido:7"). Chame dentro de pg/transaction quando houver mais de um
;; movimento por operação. O estorno soma os movimentos da referência por loja
;; e devolve o saldo líquido à loja de onde saiu, então repetir um estorno não
;; devolve estoque duas vezes.
(ns bakery.repository.stock
  (:require [bakery.db.postgres :as pg]))

(def manual-types
  "Tipos que o painel permite lançar à mão, com o sinal aplicado."
  {"inbound" 1 "loss" -1 "adjustment" 1})

(defn- record!
  [db {:keys [product-id store-id quantity kind reason reference user-id]} balance]
  (pg/run! db (str "INSERT INTO stock_movements"
                        " (product_id, store_id, kind, quantity, balance, reason, reference, user_id)"
                        " VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS integer), ?, ?, ?)")
                [product-id store-id kind quantity balance reason reference user-id]))

(defn move!
  "Soma `quantity` (com sinal) ao estoque do produto na loja `:store-id` e
  registra o movimento. Devolve o saldo novo. Lança ex-info {:kind
  :insufficient-stock :product nome :balance s} se o saldo ficaria negativo,
  e {:kind :missing-product} se o produto (ou a loja) não existe.
  Quantidade 0 não registra."
  [db {:keys [product-id store-id quantity] :as mov}]
  (let [r (pg/query-one db (str "UPDATE store_stock SET stock = stock + CAST(? AS integer)"
                                   " WHERE store_id = ? AND product_id = ? AND stock + CAST(? AS integer) >= 0"
                                   " RETURNING stock")
                           [quantity store-id product-id quantity])]
    (cond
      (and r (zero? quantity)) (:stock r)
      r (do (record! db mov (:stock r)) (:stock r))
      :else (let [p (pg/query-one db (str "SELECT p.name, e.stock FROM products p"
                                             " JOIN store_stock e ON e.product_id = p.id AND e.store_id = ?"
                                             " WHERE p.id = ?")
                                     [store-id product-id])]
              (throw (ex-info (if p (str "Estoque insuficiente de " (:name p)) "Produto inexistente")
                              (if p
                                {:kind :insufficient-stock :product (:name p) :balance (:stock p)}
                                {:kind :missing-product :product-id product-id})))))))

(defn decrease-to-zero!
  "Baixa até `quantity` unidades sem deixar o saldo negativo (pedido do
  iFood já aceito pela loja `:store-id`). Registra só o que de fato saiu e
  devolve essa quantidade (0 se o produto não existe ou está zerado)."
  [db {:keys [product-id store-id quantity] :as mov}]
  (let [r (pg/query-one db (str "WITH before AS (SELECT store_id, product_id, stock FROM store_stock"
                                   " WHERE store_id = ? AND product_id = ? FOR UPDATE)"
                                   " UPDATE store_stock e SET stock = e.stock - LEAST(a.stock, CAST(? AS integer))"
                                   " FROM before a WHERE e.store_id = a.store_id AND e.product_id = a.product_id"
                                   " RETURNING e.stock AS balance, a.stock - e.stock AS downloaded")
                           [store-id product-id quantity])
        downloaded (or (:downloaded r) 0)]
    (when (pos? downloaded)
      (record! db (assoc mov :quantity (- downloaded)) (:balance r)))
    downloaded))

(defn reverse!
  "Devolve ao estoque o saldo líquido dos movimentos de `reference`
  (cancelamento de venda ou pedido), cada produto na loja de onde saiu.
  Idempotente. Devolve o número de saldos estornados."
  [db reference kind user-id reason]
  (let [net (pg/query db (str "SELECT store_id, product_id, SUM(quantity) AS net FROM stock_movements"
                                       " WHERE reference = ? GROUP BY store_id, product_id HAVING SUM(quantity) < 0"
                                       " ORDER BY store_id, product_id")
                               [reference])]
    (doseq [{:keys [store_id product_id net]} net]
      (move! db {:product-id product_id :store-id store_id :quantity (- net) :kind kind
                       :reason reason :reference reference :user-id user-id}))
    (count net)))

(defn history
  "Últimos `limit` movimentos do produto na loja, mais recentes primeiro."
  [db product-id store-id limit]
  (pg/query db (str "SELECT m.id, m.kind, m.quantity, m.balance, m.reason, m.reference,"
                        " u.name AS user,"
                        " to_char(m.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS created_at"
                        " FROM stock_movements m LEFT JOIN users u ON u.id = m.user_id"
                        " WHERE m.store_id = ? AND m.product_id = ? ORDER BY m.created_at DESC, m.id DESC LIMIT CAST(? AS integer)")
                [store-id product-id limit]))

(defn by-store
  "Saldo do produto em cada loja, por nome da loja."
  [db product-id]
  (pg/query db (str "SELECT l.id AS store_id, l.name AS store, e.stock, p.minimum_stock,"
                        " e.stock < p.minimum_stock AS low"
                        " FROM store_stock e JOIN stores l ON l.id = e.store_id JOIN products p ON p.id = e.product_id"
                        " WHERE e.product_id = ? ORDER BY lower(l.name), l.id")
                [product-id]))

(defn below-minimum
  "Saldos abaixo do mínimo do produto, do mais crítico ao menos, com :store.
  `store-id` nil olha a rede inteira. Só entram produtos que a loja trabalha,
  isto é, que já tiveram algum movimento nela: uma loja nova, com saldo 0 de
  tudo, não enche a lista de reposição."
  [db store-id]
  (pg/query db (str "SELECT p.id, p.name, p.category, e.stock, p.minimum_stock, l.id AS store_id, l.name AS store"
                        " FROM store_stock e JOIN products p ON p.id = e.product_id JOIN stores l ON l.id = e.store_id"
                        " WHERE e.stock < p.minimum_stock AND (CAST(? AS bigint) IS NULL OR e.store_id = ?)"
                        " AND EXISTS (SELECT 1 FROM stock_movements m"
                        " WHERE m.store_id = e.store_id AND m.product_id = e.product_id)"
                        " ORDER BY e.stock - p.minimum_stock, p.name, lower(l.name)")
                [store-id store-id]))
