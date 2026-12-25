;; bakery.repository.promotions — cadastro das promoções do PDV.
;;
;; As linhas saem no formato que bakery.model.promotion espera: percentual em
;; string decimal, horas inteiras e datas AAAA-MM-DD.
(ns bakery.repository.promotions
  (:require [bakery.db.postgres :as pg]))

(def ^:private columns
  (str "SELECT p.id, p.name, p.kind, p.product_id, pr.name AS product, p.category, p.buy, p.pay,"
       " p.percent::text AS percent, p.start_hour, p.end_hour,"
       " to_char(p.starts_on, 'YYYY-MM-DD') AS starts_on, to_char(p.ends_on, 'YYYY-MM-DD') AS ends_on, p.active"
       " FROM promotions p LEFT JOIN products pr ON pr.id = p.product_id"))

(defn list-all
  "Todas as promoções, ativas primeiro e mais recentes antes."
  [db]
  (pg/query db (str columns " ORDER BY p.active DESC, p.id DESC") []))

(defn active
  "Promoções ativas; a vigência por data e hora é conferida pelo modelo."
  [db]
  (pg/query db (str columns " WHERE p.active ORDER BY p.id") []))

(defn create!
  "Grava a promoção validada por model.promotion/validate. Devolve o id."
  [db user-id {:keys [name kind product_id category buy pay percent start_hour end_hour starts_on ends_on]}]
  (:id (pg/query-one
        db
        (str "INSERT INTO promotions (name, kind, product_id, category, buy, pay, percent,"
             " start_hour, end_hour, starts_on, ends_on, created_by) VALUES (?, ?, ?, ?, CAST(? AS integer),"
             " CAST(? AS integer), CAST(? AS numeric), CAST(? AS integer), CAST(? AS integer),"
             " CAST(? AS date), CAST(? AS date), ?) RETURNING id")
        [name kind product_id category buy pay percent start_hour end_hour starts_on ends_on user-id])))

(defn toggle!
  "Ativa a promoção desativada e vice-versa. Devolve o novo estado, ou nil
  quando a promoção não existe."
  [db id]
  (:active (pg/query-one db "UPDATE promotions SET active = NOT active WHERE id = ? RETURNING active" [id])))

(defn fetch
  [db id]
  (pg/query-one db (str columns " WHERE p.id = ?") [id]))
