;; bakery.repository.stores — lojas da rede e seus terminais (caixas físicos).
;;
;; Cada loja pertence a uma região da rede e tem endereço, fuso horário e
;; horário de funcionamento (opens/closes como "HH:MM").
;; Cada terminal tem no máximo um caixa aberto (índice único parcial
;; caixas_um_aberto_por_terminal). Terminais são desativados, nunca apagados,
;; porque caixas e vendas antigas apontam para eles.
(ns bakery.repository.stores
  (:require [bakery.db.postgres :as pg]))

(def ^:private terminal-columns
  (str "SELECT t.id, t.name, t.active, t.store_id, l.name AS store,"
       " EXISTS (SELECT 1 FROM registers c WHERE c.terminal_id = t.id AND c.closed_at IS NULL) AS register_open"
       " FROM terminals t JOIN stores l ON l.id = t.store_id"))

(def ^:private store-columns
  (str "SELECT l.id, l.name, l.cnpj, l.city, l.address, l.timezone, r.name AS region,"
       " to_char(l.opens, 'HH24:MI') AS opens, to_char(l.closes, 'HH24:MI') AS closes"
       " FROM stores l JOIN regions r ON r.id = l.region_id"))

(defn list-all
  "Lojas em ordem de nome, cada uma com :terminals (ativos primeiro)."
  [db]
  (let [stores (pg/query db (str store-columns " ORDER BY lower(l.name), l.id") [])
        terminals (pg/query db (str terminal-columns " ORDER BY t.active DESC, lower(t.name), t.id") [])]
    (mapv (fn [l] (assoc l :terminals (filterv #(= (:id l) (:store_id %)) terminals))) stores)))

(defn regions
  "Nomes das regiões da rede, em ordem."
  [db]
  (mapv :name (pg/query db "SELECT name FROM regions ORDER BY lower(name)" [])))

(defn- region-id!
  "Id da região `name` (sem diferenciar caixa), criada se ainda não existe."
  [db name]
  (pg/run! db (str "INSERT INTO regions (network_id, name) SELECT min(id), ? FROM networks"
                        " ON CONFLICT (network_id, lower(name)) DO NOTHING")
                [name])
  (:id (pg/query-one db "SELECT id FROM regions WHERE lower(name) = lower(?)" [name])))

(defn create!
  "Cadastra a loja validada na região pedida (criada se nova), numa
  transação; o gatilho dá à loja saldo 0 de cada produto. Devolve o id.
  Lança SQLException 23505 para nome ou CNPJ repetido."
  [db {:keys [name cnpj city region address timezone opens closes]}]
  (pg/transaction
   db
   (fn [tx]
     (:id (pg/query-one tx (str "INSERT INTO stores (name, cnpj, city, region_id, address, timezone, opens, closes)"
                                   " VALUES (?, ?, ?, ?, ?, ?, CAST(? AS time), CAST(? AS time)) RETURNING id")
                           [name cnpj city (region-id! tx region) address timezone opens closes])))))

(defn hq-id
  "A loja Matriz (menor id): recebe os pedidos do iFood e é a loja de quem
  ainda não escolheu terminal."
  [db]
  (:id (pg/query-one db "SELECT min(id) AS id FROM stores" [])))

(defn fetch
  [db id]
  (pg/query-one db (str store-columns " WHERE l.id = ?") [id]))

(defn create-terminal!
  "Cadastra o terminal `name` na loja. Devolve o id. Lança SQLException 23505
  para nome repetido na mesma loja."
  [db store-id name]
  (:id (pg/query-one db "INSERT INTO terminals (store_id, name) VALUES (?, ?) RETURNING id" [store-id name])))

(defn terminal
  "Terminal `id` com o nome da loja, ou nil."
  [db id]
  (pg/query-one db (str terminal-columns " WHERE t.id = ?") [id]))

(defn active-terminals
  "Terminais ativos de todas as lojas, agrupáveis por :store."
  [db]
  (pg/query db (str terminal-columns " WHERE t.active ORDER BY lower(l.name), lower(t.name), t.id") []))

(defn deactivate-terminal!
  "Desativa o terminal se ele não tiver caixa aberto. Devolve true se mudou."
  [db id]
  (= 1 (pg/run! db (str "UPDATE terminals SET active = false WHERE id = ? AND active"
                             " AND NOT EXISTS (SELECT 1 FROM registers WHERE terminal_id = ? AND closed_at IS NULL)")
                     [id id])))

(defn sales-today
  "Vendas pagas de hoje, no fuso de cada loja, por loja: [{:store :n :total}],
  incluindo lojas sem vendas."
  [db]
  (pg/query db (str "SELECT l.id, l.name AS store, COUNT(v.id) AS n, COALESCE(SUM(v.total), 0)::text AS total"
                        " FROM stores l LEFT JOIN sales v ON v.store_id = l.id AND v.status = 'PAID'"
                        " AND (v.created_at AT TIME ZONE l.timezone)::date = (now() AT TIME ZONE l.timezone)::date"
                        " GROUP BY l.id, l.name ORDER BY SUM(v.total) DESC NULLS LAST, lower(l.name)")
                []))
