;; bakery.repository.reports — consultas agregadas para painel e relatórios.
;;
;; Todos os períodos são dias locais de São Paulo [de, ate], inclusive, como
;; texto AAAA-MM-DD. Valores monetários saem como strings decimais.
(ns bakery.repository.reports
  (:require [bakery.db.postgres :as pg]))

(def ^:private timezone "'America/Sao_Paulo'")

(defn- in-period
  "Condição SQL: a coluna `col` cai entre os dias locais ? e ? (inclusive)."
  [col]
  (str col " >= CAST(? AS date)::timestamp AT TIME ZONE " timezone
       " AND " col " < (CAST(? AS date) + 1)::timestamp AT TIME ZONE " timezone))

(defn counter
  "{:sales :revenue :discounts :cancelled :cancelled_value} do PDV."
  [db from to]
  (pg/query-one db (str "SELECT COUNT(*) FILTER (WHERE status = 'PAID') AS sales,"
                           " COALESCE(SUM(total) FILTER (WHERE status = 'PAID'), 0)::text AS revenue,"
                           " COALESCE(SUM(discount) FILTER (WHERE status = 'PAID'), 0)::text AS discounts,"
                           " COUNT(*) FILTER (WHERE status = 'CANCELLED') AS cancelled,"
                           " COALESCE(SUM(total) FILTER (WHERE status = 'CANCELLED'), 0)::text AS cancelled_value"
                           " FROM sales WHERE " (in-period "created_at"))
                   [from to]))

(defn by-method
  [db from to]
  (pg/query db (str "SELECT method, COUNT(*) AS n, SUM(total)::text AS total FROM sales"
                        " WHERE status = 'PAID' AND " (in-period "created_at")
                        " GROUP BY method ORDER BY SUM(total) DESC")
                [from to]))

(defn by-hour
  [db from to]
  (pg/query db (str "SELECT CAST(EXTRACT(HOUR FROM created_at AT TIME ZONE " timezone ") AS integer) AS hour,"
                        " COUNT(*) AS n, SUM(total)::text AS total FROM sales"
                        " WHERE status = 'PAID' AND " (in-period "created_at") " GROUP BY 1 ORDER BY 1")
                [from to]))

(defn- by-day
  [db table date-column value-column filter from to]
  (pg/query db (str "SELECT to_char((" date-column " AT TIME ZONE " timezone ")::date, 'YYYY-MM-DD') AS day,"
                        " COUNT(*) AS n, SUM(" value-column ")::text AS total FROM " table
                        " WHERE " filter " AND " (in-period date-column) " GROUP BY 1 ORDER BY 1")
                [from to]))

(defn counter-by-day [db from to] (by-day db "sales" "created_at" "total" "status = 'PAID'" from to))

(defn ifood-by-day [db from to] (by-day db "orders" "received_at" "total" "status <> 'CANCELLED'" from to))

(defn top-products
  "Os `limit` produtos de maior faturamento (balcão + iFood)."
  [db from to limit]
  (pg/query db (str "SELECT name, SUM(qty) AS quantity, SUM(value)::text AS revenue FROM ("
                        " SELECT i.name, i.quantity AS qty, i.quantity * i.unit_price AS value"
                        " FROM sale_items i JOIN sales v ON v.id = i.sale_id"
                        " WHERE v.status = 'PAID' AND " (in-period "v.created_at")
                        " UNION ALL"
                        " SELECT i.name, i.quantity, i.quantity * i.unit_price"
                        " FROM order_items i JOIN orders p ON p.id = i.order_id"
                        " WHERE p.status <> 'CANCELLED' AND " (in-period "p.received_at")
                        ") t GROUP BY name ORDER BY SUM(value) DESC, name LIMIT CAST(? AS integer)")
                [from to from to limit]))

(defn ifood
  [db from to]
  (pg/query-one db (str "SELECT COUNT(*) FILTER (WHERE status <> 'CANCELLED') AS orders,"
                           " COALESCE(SUM(total) FILTER (WHERE status <> 'CANCELLED'), 0)::text AS revenue,"
                           " COUNT(*) FILTER (WHERE status = 'CANCELLED') AS cancelled"
                           " FROM orders WHERE " (in-period "received_at"))
                   [from to]))

(defn preorders
  [db from to]
  (pg/query-one db (str "SELECT COUNT(*) FILTER (WHERE status <> 'CANCELLED') AS preorders,"
                           " COALESCE(SUM(value) FILTER (WHERE status = 'DELIVERED'), 0)::text AS delivered,"
                           " COALESCE(SUM(deposit) FILTER (WHERE status <> 'CANCELLED'), 0)::text AS deposits"
                           " FROM preorders WHERE " (in-period "created_at"))
                   [from to]))

(defn losses
  "Unidades perdidas no período e o valor pelo preço atual de venda."
  [db from to]
  (pg/query-one db (str "SELECT COALESCE(SUM(-m.quantity), 0) AS units,"
                           " COALESCE(SUM(-m.quantity * p.price), 0)::text AS value"
                           " FROM stock_movements m JOIN products p ON p.id = m.product_id"
                           " WHERE m.kind = 'loss' AND " (in-period "m.created_at"))
                   [from to]))

(defn detailed-sales
  "Uma linha por venda do período, com os itens resumidos (CSV)."
  [db from to]
  (pg/query db (str "SELECT v.id, to_char(v.created_at AT TIME ZONE " timezone ", 'DD/MM/YYYY HH24:MI') AS date,"
                        " COALESCE(u.name, '') AS operator, v.method, v.status, v.subtotal::text AS subtotal,"
                        " v.discount::text AS discount, v.total::text AS total,"
                        " string_agg(i.quantity || 'x ' || i.name, ', ' ORDER BY i.id) AS items"
                        " FROM sales v LEFT JOIN users u ON u.id = v.user_id"
                        " JOIN sale_items i ON i.sale_id = v.id"
                        " WHERE " (in-period "v.created_at") " GROUP BY v.id, u.name ORDER BY v.id")
                [from to]))

(defn orders-in-progress
  "Contagem dos pedidos iFood ainda não entregues nem cancelados."
  [db]
  (:n (pg/query-one db "SELECT COUNT(*) AS n FROM orders WHERE status IN ('RECEIVED', 'CONFIRMED', 'DISPATCHED')" [])))
