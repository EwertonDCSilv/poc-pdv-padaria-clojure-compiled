;; bakery.repository.register — abertura, withdrawal/deposit e fechamento do caixa.
;;
;; Cada terminal tem no máximo um caixa aberto (índice único parcial
;; caixas_um_aberto_por_terminal); terminais diferentes vendem ao mesmo tempo.
;; Valores monetários saem como strings decimais e datas como ISO-8601 UTC.
(ns bakery.repository.register
  (:require [bakery.db.postgres :as pg]))

(def ^:private iso "'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"'")

(def ^:private columns
  (str "SELECT c.id, c.change_float::text AS change_float,"
       " to_char(c.opened_at AT TIME ZONE 'UTC', " iso ") AS opened_at,"
       " to_char(c.closed_at AT TIME ZONE 'UTC', " iso ") AS closed_at,"
       " c.expected_cash::text AS expected_cash, c.counted_cash::text AS counted_cash,"
       " c.note, ua.name AS opened_by, uf.name AS closed_by,"
       " c.terminal_id, t.name AS terminal, t.store_id, l.name AS store"
       " FROM registers c LEFT JOIN users ua ON ua.id = c.opened_by"
       " LEFT JOIN users uf ON uf.id = c.closed_by"
       " JOIN terminals t ON t.id = c.terminal_id JOIN stores l ON l.id = t.store_id"))

(defn opened
  "O caixa aberto no terminal `terminal-id`, ou nil."
  [db terminal-id]
  (pg/query-one db (str columns " WHERE c.closed_at IS NULL AND c.terminal_id = ?"
                         (when (:tx-connection db) " FOR UPDATE OF c")) [terminal-id]))

(defn hold-open!
  "Trava o caixa na transação antes de vender, lançar, confirmar ou fechar.
  A mesma ordem (caixa -> venda -> produto) evita ciclos entre esses fluxos."
  [db id]
  (when-not (:tx-connection db)
    (throw (ex-info "Lock de caixa exige transação" {:kind :no-transaction})))
  (let [c (pg/query-one db "SELECT id, closed_at FROM registers WHERE id = ? FOR UPDATE" [id])]
    (when (and c (nil? (:closed_at c))) c)))

(defn open
  "Quantidade de caixas abertos em toda a rede."
  [db]
  (:n (pg/query-one db "SELECT COUNT(*) AS n FROM registers WHERE closed_at IS NULL" [])))

(defn fetch
  [db id]
  (pg/query-one db (str columns " WHERE c.id = ?") [id]))

(defn history
  "Últimos caixas fechados da loja `store-id`."
  [db store-id limit]
  (pg/query db (str columns " WHERE c.closed_at IS NOT NULL AND t.store_id = ?"
                        " ORDER BY c.id DESC LIMIT CAST(? AS integer)")
                [store-id limit]))

(defn open!
  "Abre o caixa do terminal com o fundo de troco `cash_float`. Devolve o id. Lança
  SQLException 23505 se o terminal já tem um caixa aberto."
  [db terminal-id user-id cash_float]
  (:id (pg/query-one db (str "INSERT INTO registers (terminal_id, opened_by, change_float)"
                                " VALUES (?, ?, CAST(? AS numeric)) RETURNING id")
                        [terminal-id user-id cash_float])))

(defn post!
  "Registra sangria ou suprimento no caixa `register-id`."
  [db register-id {:keys [kind value reason]} user-id]
  (:id (pg/query-one db (str "INSERT INTO register_movements (register_id, kind, value, reason, user_id)"
                                " VALUES (?, ?, CAST(? AS numeric), ?, ?) RETURNING id")
                        [register-id kind value reason user-id])))

(defn movements
  [db register-id]
  (pg/query db (str "SELECT m.id, m.kind, m.value::text AS value, m.reason, u.name AS user,"
                        " to_char(m.created_at AT TIME ZONE 'UTC', " iso ") AS created_at"
                        " FROM register_movements m LEFT JOIN users u ON u.id = m.user_id"
                        " WHERE m.register_id = ? ORDER BY m.id")
                [register-id]))

(defn totals-by-method
  "[{:method :n :total}] das vendas PAGAS do caixa."
  [db register-id]
  (pg/query db (str "SELECT method, COUNT(*) AS n, SUM(total)::text AS total FROM sales"
                        " WHERE register_id = ? AND status = 'PAID' GROUP BY method ORDER BY method")
                [register-id]))

(defn close!
  "Fecha o caixa `id` se ainda estiver aberto. Devolve true se fechou."
  [db id user-id {:keys [expected counted note]}]
  (= 1 (pg/run! db (str "UPDATE registers SET closed_at = now(), closed_by = ?,"
                             " expected_cash = CAST(? AS numeric), counted_cash = CAST(? AS numeric),"
                             " note = ? WHERE id = ? AND closed_at IS NULL")
                     [user-id expected counted note id])))

(defn pending-pix
  "Quantidade de vendas PIX ainda pendentes no caixa."
  [db register-id]
  (:n (pg/query-one db "SELECT COUNT(*) AS n FROM sales WHERE register_id = ? AND status = 'PENDING'"
                       [register-id])))
