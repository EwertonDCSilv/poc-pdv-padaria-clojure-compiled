;; bakery.repository.orders — persistência dos pedidos do iFood.
;;
;; A gravação é transacional e idempotente: ifood_id é UNIQUE e o INSERT usa
;; ON CONFLICT DO NOTHING, então reprocessar uma mensagem (entrega
;; at-least-once do Kafka) não duplica pedido nem baixa estoque duas vezes.
(ns bakery.repository.orders
  (:require [bakery.db.postgres :as pg]
            [bakery.repository.stock :as stock]))

(def ^:private columns
  (str "SELECT id, ifood_id, code, customer, address, subtotal::text AS subtotal,"
       " delivery_fee::text AS delivery_fee, total::text AS total, status,"
       " to_char(received_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS received_at,"
       " kafka_partition, kafka_offset FROM orders"))

(defn- insert-header!
  "Insere o pedido na Matriz (a loja ligada ao iFood); devolve {:id
  :store_id}, ou nil se o ifood_id já existia."
  [db p origin]
  (pg/query-one
   db
   (str "INSERT INTO orders (ifood_id, code, customer, address, subtotal, delivery_fee,"
        " total, ifood_created_at, kafka_partition, kafka_offset, store_id)"
        " VALUES (?, ?, ?, ?, CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric),"
        " CAST(? AS timestamptz), CAST(? AS integer), ?, (SELECT min(id) FROM stores))"
        " ON CONFLICT (ifood_id) DO NOTHING RETURNING id, store_id")
   [(:ifood-id p) (:code p) (:customer p) (:address p) (:subtotal p) (:delivery-fee p)
    (:total p) (:ifood-created-at p) (:partition origin) (:offset origin)]))

(defn reference [id] (str "order:" id))

(defn- insert-item!
  "Grava o item e baixa o estoque do produto correspondente, se existir, pelo
  livro de estoque da loja do pedido (sem deixar o saldo negativo: o pedido
  já foi aceito)."
  [db {order-id :id store-id :store_id} {:keys [product-id name quantity unit-price]}]
  (let [product (when product-id
                  (:id (pg/query-one db "SELECT id FROM products WHERE id = ?" [product-id])))]
    (pg/run! db (str "INSERT INTO order_items (order_id, product_id, name, quantity, unit_price)"
                          " VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS numeric))")
                  [order-id product name quantity unit-price])
    (when product
      (stock/decrease-to-zero! db {:product-id product :store-id store-id :quantity quantity :kind "order"
                                    :reference (reference order-id) :reason "pedido iFood"}))))

(defn record!
  "Grava o pedido com itens e baixa de estoque numa transação. `origin` é
  {:partition :offset} do registro Kafka. Devolve o id, ou nil se duplicado."
  [db order origin]
  (pg/transaction
   db
   (fn [tx]
     (when-let [header (insert-header! tx order origin)]
       (doseq [it (sort-by :product-id (:items order))]
         (insert-item! tx header it))
       (:id header)))))

(defn list-all
  "Pedidos mais recentes primeiro; `status` vazio lista todos (até 100)."
  [db status]
  (if (seq status)
    (pg/query db (str columns " WHERE status = ? ORDER BY received_at DESC, id DESC LIMIT 100") [status])
    (pg/query db (str columns " ORDER BY received_at DESC, id DESC LIMIT 100") [])))

(defn fetch
  "Pedido `id` com :items, ou nil."
  [db id]
  (when-let [p (pg/query-one db (str columns " WHERE id = ?") [id])]
    (assoc p :items (pg/query db (str "SELECT product_id, name, quantity,"
                                          " unit_price::text AS unit_price,"
                                          " (quantity * unit_price)::text AS total"
                                          " FROM order_items WHERE order_id = ? ORDER BY id")
                                  [id]))))

(defn change-status!
  "Muda o status de `from` para `to` só se o pedido ainda está em `from`
  (controle otimista). Cancelamento devolve ao estoque exatamente o que o
  pedido baixou (livro de estoque). Se mudou, chama (efeito tx) na mesma
  transação (outbox, auditoria) e devolve true."
  [db id from to user-id effect]
  (pg/transaction
   db
   (fn [tx]
     (let [changed (= 1 (pg/run! tx "UPDATE orders SET status = ? WHERE id = ? AND status = ?"
                                    [to id from]))]
       (when (and changed (= to "CANCELLED"))
         (stock/reverse! tx (reference id) "cancellation" user-id (str "pedido iFood #" id " cancelado")))
       (when changed
         (effect tx))
       changed))))

(defn count-by-status
  [db]
  (pg/query db "SELECT status, COUNT(*) AS n FROM orders GROUP BY status ORDER BY status" []))
