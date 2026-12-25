;; bakery.repository.audit — trilha de auditoria das ações do painel.
;;
;; Guarda quem fez, o quê, em qual registro e quando. O nome do usuário é
;; copiado para a linha, então a trilha sobrevive à exclusão da conta.
(ns bakery.repository.audit
  (:require [clojure.string :as str]
            [bakery.db.postgres :as pg]))

(defn- limit [s n]
  (when s
    (let [s (str s)]
      (if (> (count s) n) (subs s 0 n) s))))

(defn record!
  "Grava a ação `action` (\"produto.criar\") de `user` (mapa com :id :name,
  ou nil) sobre `entity`/`entity-id`, com um `detail` livre."
  [db user action entity entity-id detail]
  (pg/run! db (str "INSERT INTO audit (user_id, user_name, action, entity, entity_id, detail)"
                        " VALUES (?, ?, ?, ?, ?, ?)")
                [(:id user) (limit (:name user) 120) action entity entity-id (limit detail 500)]))

(defn list-all
  "Até 200 registros mais recentes; `filter` pode ter :action (prefixo, como
  \"venda\") e :user (trecho do nome)."
  [db {:keys [action user]}]
  (pg/query db (str "SELECT id, user_name, action, entity, entity_id, detail,"
                        " to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS created_at"
                        " FROM audit WHERE action LIKE ? AND COALESCE(user_name, '') ILIKE ?"
                        " ORDER BY created_at DESC, id DESC LIMIT 200")
                [(str (str/trim (str action)) "%") (str "%" (str/trim (str user)) "%")]))

(defn actions
  "Prefixos de ação existentes (\"caixa\", \"produto\"...), para o filtro."
  [db]
  (mapv :prefix (pg/query db (str "SELECT DISTINCT split_part(action, '.', 1) AS prefix"
                                       " FROM audit ORDER BY 1")
                               [])))
