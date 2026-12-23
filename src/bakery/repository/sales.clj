;; bakery.repository.sales — vendas de balcão (PDV) e seus itens.
;;
;; `record!` grava venda (com loja, CPF e descontos de promoção), itens e a
;; baixa de estoque (referência
;; "venda:<id>"); chame-o dentro de pg/transaction junto com a outbox e a
;; auditoria, para que tudo aconteça ou nada aconteça.
(ns bakery.repository.sales
  (:require [bakery.db.postgres :as pg]
            [bakery.repository.register :as registers]
            [bakery.repository.stock :as stock]))

(def ^:private columns
  (str "SELECT v.id, v.register_id, v.subtotal::text AS subtotal, v.discount::text AS discount,"
       " v.total::text AS total, v.method, v.received::text AS received, v.change_due::text AS change_due,"
       " v.status, v.pix_txid, v.cancellation_reason, u.name AS operator, uc.name AS cancelled_by,"
       " v.promotion_discount::text AS promotion_discount, v.cpf, v.store_id, l.name AS store,"
       " to_char(v.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS created_at"
       " FROM sales v JOIN stores l ON l.id = v.store_id LEFT JOIN users u ON u.id = v.user_id"
       " LEFT JOIN users uc ON uc.id = v.cancelled_by"))

(defn reference [id] (str "sale:" id))

(defn record!
  "Grava a venda montada por model.sale/build no `register` ({:id :store_id}) e
  baixa o estoque de cada item. Lança ex-info :insufficient-stock (a
  transação do chamador desfaz tudo). Devolve o id."
  [db register user-id sale txid-fn]
  (when-not (registers/hold-open! db (:id register))
    (throw (ex-info "Caixa já fechado" {:kind :closed-register})))
  (let [id (:id (pg/query-one
                 db
                 (str "INSERT INTO sales (register_id, store_id, user_id, subtotal, promotion_discount, discount,"
                      " total, method, received, change_due, status, cpf) VALUES (?, ?, ?, CAST(? AS numeric),"
                      " CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric), ?, CAST(? AS numeric),"
                      " CAST(? AS numeric), ?, ?) RETURNING id")
                 [(:id register) (:store_id register) user-id (:subtotal sale) (or (:promotion_discount sale) "0")
                  (:discount sale) (:total sale) (:method sale) (:received sale) (:change_due sale) (:status sale)
                  (:cpf sale)]))]
    (when (= "PENDING" (:status sale))
      (pg/run! db "UPDATE sales SET pix_txid = ? WHERE id = ?" [(txid-fn id) id]))
    (doseq [{:keys [product_id name quantity unit_price discount promotion]} (sort-by :product_id (:items sale))]
      (pg/run! db (str "INSERT INTO sale_items (sale_id, product_id, name, quantity, unit_price,"
                            " discount, promotion) VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS numeric),"
                            " CAST(? AS numeric), ?)")
                    [id product_id name quantity unit_price (or discount "0") promotion])
      (stock/move! db {:product-id product_id :store-id (:store_id register)
                               :quantity (- quantity) :kind "sale"
                               :reference (reference id) :user-id user-id}))
    id))

(defn fetch
  "Venda `id` com :items, ou nil."
  [db id]
  (when-let [v (pg/query-one db (str columns " WHERE v.id = ?") [id])]
    (assoc v :items (pg/query db (str "SELECT product_id, name, quantity, unit_price::text AS unit_price,"
                                          " discount::text AS discount, promotion,"
                                          " (quantity * unit_price)::text AS total"
                                          " FROM sale_items WHERE sale_id = ? ORDER BY id")
                                  [id]))))

(defn recent
  "Últimas vendas do caixa, mais recentes primeiro."
  [db register-id limit]
  (pg/query db (str columns " WHERE v.register_id = ? ORDER BY v.id DESC LIMIT CAST(? AS integer)")
                [register-id limit]))

(defn confirm-pix!
  "PENDENTE -> PAGA. Devolve true se mudou."
  [db id]
  (= 1 (pg/run! db "UPDATE sales SET status = 'PAID' WHERE id = ? AND status = 'PENDING'" [id])))

(defn cancel!
  "Cancela a venda (se ainda não cancelada) e devolve o estoque. Devolve true
  se cancelou."
  [db id user-id reason expected-status]
  (let [changed (= 1 (pg/run! db (str "UPDATE sales SET status = 'CANCELLED', cancelled_at = now(),"
                                         " cancelled_by = ?, cancellation_reason = ?"
                                         " WHERE id = ? AND status = ? AND status <> 'CANCELLED'")
                                 [user-id reason id expected-status]))]
    (when changed
      (stock/reverse! db (reference id) "reversal" user-id (str "cancelamento da venda #" id)))
    changed))
