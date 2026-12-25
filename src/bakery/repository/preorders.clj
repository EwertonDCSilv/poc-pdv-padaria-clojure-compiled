;; bakery.repository.preorders — persistência das encomendas.
;;
;; A retirada é gravada como TIMESTAMPTZ a partir da hora local de São Paulo e
;; lida de volta como texto local (:local_pickup "2026-12-10T14:30" e
;; :day "2026-12-10").
(ns bakery.repository.preorders
  (:require [bakery.db.postgres :as pg]))

(def ^:private timezone "'America/Sao_Paulo'")

(def ^:private columns
  (str "SELECT e.id, e.customer, e.phone, e.email, e.description, e.value::text AS value,"
       " e.deposit::text AS deposit, (e.value - e.deposit)::text AS balance, e.status, e.note,"
       " to_char(e.pickup_at AT TIME ZONE " timezone ", 'YYYY-MM-DD\"T\"HH24:MI') AS local_pickup,"
       " to_char(e.pickup_at AT TIME ZONE " timezone ", 'YYYY-MM-DD') AS day,"
       " to_char(e.pickup_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS pickup_at,"
       " to_char(e.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS created_at,"
       " u.name AS created_by"
       " FROM preorders e LEFT JOIN users u ON u.id = e.created_by"))

(defn create!
  "Insere a encomenda validada; devolve o id."
  [db {:keys [customer phone email description value deposit pickup note]} user-id]
  (:id (pg/query-one db (str "INSERT INTO preorders (customer, phone, email, description, value, deposit,"
                                " pickup_at, note, created_by) VALUES (?, ?, ?, ?, CAST(? AS numeric),"
                                " CAST(? AS numeric), CAST(? AS timestamp) AT TIME ZONE " timezone ", ?, ?) RETURNING id")
                        [customer phone email description value deposit pickup note user-id])))

(defn fetch
  [db id]
  (pg/query-one db (str columns " WHERE e.id = ?") [id]))

(defn open
  "Encomendas ainda não entregues nem canceladas (inclusive atrasadas)."
  [db]
  (pg/query db (str columns " WHERE e.status NOT IN ('DELIVERED', 'CANCELLED') ORDER BY e.pickup_at") []))

(defn by-status
  "Últimas 100 encomendas no `status`."
  [db status]
  (pg/query db (str columns " WHERE e.status = ? ORDER BY e.pickup_at DESC LIMIT 100") [status]))

(defn count-by-status
  [db]
  (pg/query db "SELECT status, COUNT(*) AS n FROM preorders GROUP BY status" []))

(defn of-day
  "Encomendas abertas com retirada no dia local `day` (AAAA-MM-DD)."
  [db day]
  (pg/query db (str columns " WHERE e.status NOT IN ('DELIVERED', 'CANCELLED')"
                        " AND (e.pickup_at AT TIME ZONE " timezone ")::date = CAST(? AS date)"
                        " ORDER BY e.pickup_at")
                [day]))

(defn change-status!
  "Controle otimista como nos pedidos; chama (efeito tx) se mudou."
  [db id from to effect]
  (pg/transaction
   db
   (fn [tx]
     (let [changed (= 1 (pg/run! tx "UPDATE preorders SET status = ? WHERE id = ? AND status = ?" [to id from]))]
       (when changed (effect tx))
       changed))))

(defn to-remind
  "Encomendas abertas com e-mail, retirada nas próximas 24 h e sem lembrete."
  [db]
  (pg/query db (str columns " WHERE e.status IN ('SCHEDULED', 'IN_PRODUCTION', 'READY') AND e.email IS NOT NULL"
                        " AND e.reminder_at IS NULL AND e.pickup_at > now()"
                        " AND e.pickup_at <= now() + interval '24 hours' ORDER BY e.pickup_at")
                []))

(defn mark-reminder!
  [db id]
  (pg/run! db "UPDATE preorders SET reminder_at = now() WHERE id = ?" [id]))
