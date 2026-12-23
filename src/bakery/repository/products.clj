;; bakery.repository.products — persistência dos produtos (camada Model).
;;
;; Usa o adaptador bakery.db.postgres e devolve mapas {:id :name :category
;; :price :stock :minimum_stock}, com :price como string decimal e
;; :stock como o saldo da loja pedida (store_stock). O estoque só muda
;; pelo livro (bakery.repository.stock): criar e editar registram o
;; movimento de entrada ou ajuste correspondente na loja de quem editou.
(ns bakery.repository.products
  (:require [clojure.string :as str]
            [bakery.db.postgres :as pg]
            [bakery.repository.stock :as stock]))

(def ^:private columns
  (str "SELECT p.id, p.name, p.category, p.price::text AS price, e.stock, p.minimum_stock FROM products p"
       " JOIN store_stock e ON e.product_id = p.id AND e.store_id = ?"))

(defn list-all
  "Produtos cujo nome contém `term` (sem diferenciar caixa), por nome, com o
  estoque da loja `store-id`. `term` vazio ou nil lista todos."
  [db store-id term]
  (let [filter (str "%" (str/trim (str term)) "%")]
    (pg/with-cache db [:products :list-all store-id filter] 30000
                  #(pg/query db (str columns " WHERE p.name ILIKE ? ORDER BY p.name, p.id") [store-id filter]))))

(defn fetch
  "Produto de `id` (long) com o estoque da loja `store-id`, ou nil."
  [db store-id id]
  (pg/with-cache db [:products :fetch store-id id] 30000
                #(pg/query-one db (str columns " WHERE p.id = ?") [store-id id])))

(defn fetch-ids
  "Produtos dos `ids` pedidos, sem repetição e em ordem de id, com o estoque
  da loja `store-id`. Lê o banco diretamente, inclusive dentro da transação
  da venda. Lista vazia não faz SQL; lotes de até 500 parâmetros limitam o
  tamanho de cada consulta."
  [db store-id ids]
  (loop [remaining (sort (distinct ids))
         found []]
    (if (empty? remaining)
      found
      (let [batch (vec (take 500 remaining))
            lines (pg/query db
                                 (str columns " WHERE p.id IN ("
                                      (str/join "," (repeat (count batch) "?")) ") ORDER BY p.id")
                                 (into [store-id] batch))]
        (recur (drop 500 remaining) (into found lines))))))

(defn create!
  "Insere `product` validado com o estoque inicial lançado como entrada no
  livro da loja `store-id`, numa transação; as outras lojas começam com 0.
  Devolve o id gerado."
  [db store-id {:keys [name category price stock minimum_stock]} user-id]
  (pg/transaction
   db
   (fn [tx]
     (let [id (:id (pg/query-one
                    tx
                    (str "INSERT INTO products (name, category, price, minimum_stock)"
                         " VALUES (?, ?, CAST(? AS numeric), CAST(? AS integer)) RETURNING id")
                    [name category price minimum_stock]))]
       (stock/move! tx {:product-id id :store-id store-id :quantity stock :kind "inbound"
                                :reason "estoque inicial" :user-id user-id})
       id))))

(defn update!
  "Atualiza o produto `id` com `product` validado; a diferença para o estoque
  da loja `store-id` vira um ajuste no livro dessa loja. Devolve true se o
  produto existia."
  [db store-id id {:keys [name category price stock minimum_stock]} user-id]
  (pg/transaction
   db
   (fn [tx]
     (when-let [current (:stock (pg/query-one tx (str "SELECT e.stock FROM products p"
                                                         " JOIN store_stock e ON e.product_id = p.id AND e.store_id = ?"
                                                         " WHERE p.id = ? FOR UPDATE")
                                                 [store-id id]))]
       (pg/run! tx (str "UPDATE products SET name = ?, category = ?, price = CAST(? AS numeric),"
                             " minimum_stock = CAST(? AS integer) WHERE id = ?")
                     [name category price minimum_stock id])
       (stock/move! tx {:product-id id :store-id store-id :quantity (- stock current) :kind "adjustment"
                                :reason "edição do produto" :user-id user-id})
       true))))

(defn delete!
  "Remove o produto `id`. Devolve true se existia."
  [db id]
  (= 1 (pg/run! db "DELETE FROM products WHERE id = ?" [id])))

(defn summary
  "Totais do catálogo: quantidade de produtos e unidades em estoque na loja."
  [db store-id]
  (pg/query-one
   db
   (str "SELECT COUNT(*) AS products, COALESCE(SUM(e.stock), 0) AS units FROM products p"
        " JOIN store_stock e ON e.product_id = p.id AND e.store_id = ?")
   [store-id]))
