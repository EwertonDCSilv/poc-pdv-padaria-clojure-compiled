;; bakery.repository.products-test — e2e de bakery.repository.products:
;; seleção de produtos da venda com JDBC real e dados temporários (tabelas
;; TEMP que somem no commit), pela mesma validação do PDV. Não altera os
;; produtos persistentes do banco de execução.
(ns bakery.repository.products-test
  (:require [bakery.db.postgres :as pg]
            [bakery.http.request :as request]
            [bakery.model.sale :as sale]
            [bakery.repository.products :as products]
            [bakery.test-support :refer [check]]))

(defn run-tests
  "Executa os testes e2e de bakery.repository.products com a configuração `cfg`."
  [cfg]
  (check "seleção vazia não precisa abrir conexão" [] (products/fetch-ids nil 1 []))
  (let [db (pg/create cfg)]
    (try
      (pg/transaction
       db
       (fn [tx]
         (pg/run-script!
          tx
          (str "CREATE TEMP TABLE products (id bigint PRIMARY KEY, name text, category text,"
               " price numeric(10,2), minimum_stock integer) ON COMMIT DROP;"
               " CREATE TEMP TABLE store_stock (store_id bigint, product_id bigint, stock integer,"
               " PRIMARY KEY (store_id, product_id)) ON COMMIT DROP;"
               " INSERT INTO products SELECT g, 'Produto ' || g, 'Doces', 2.50, 10"
               " FROM generate_series(1,5000) g;"
               " INSERT INTO store_stock SELECT l, g, CASE WHEN l = 1 THEN 100 ELSE 7 END"
               " FROM generate_series(1,5000) g CROSS JOIN generate_series(1,2) l"))
         (check "IDs repetidos e ausentes não duplicam linhas" [1 2]
                    (mapv :id (products/fetch-ids tx 1 [2 1 2 999999])))
         (check "seleção preserva dados e preço decimal do banco"
                    {:id 1 :name "Produto 1" :category "Doces" :price "2.50" :stock 100 :minimum_stock 10}
                    (first (products/fetch-ids tx 1 [1])))
         (check "estoque é o da loja pedida" [100 7]
                    (mapv #(:stock (first (products/fetch-ids tx % [1]))) [1 2]))
         (check "catálogo grande devolve só o produto pedido" [4999]
                    (mapv :id (products/fetch-ids tx 1 [4999])))
         (let [ids (vec (range 1 1003))]
           (check "seleção atravessa lotes mantendo ordem e unicidade" ids
                      (mapv :id (products/fetch-ids tx 1 (concat [1002 1 999999] ids)))))
         (pg/run! tx "UPDATE products SET price = 3.75, name = 'Preço atual' WHERE id = ?" [1])
         (check "lê escrita da própria transação sem cache" ["3.75" "Preço atual"]
                    ((juxt :price :name) (first (products/fetch-ids tx 1 [1]))))
         (let [catalog (into {} (map (juxt :id identity) (products/fetch-ids tx 1 [1 2])))
               context {:day "2026-12-11" :hour 12
                         :promotions [{:name "Doces 10%" :kind "hours" :category "Doces"
                                      :percent "10.00" :start_hour 0 :end_hour 24}]}]
           (doseq [text ["method=debit"
                          "q_1=0&q_2=x&method=pix"
                          "q_1=-1&q_2=1.5&method=pix"
                          "q_1=1000&method=debit"
                          "q_999999=1&method=debit"
                          "q_1=1&q_999999=2&method=debit"
                          "q_1=2&q_2=3&method=cash&received=30&discount=10%25&cpf=52998224725"
                          "q_1=1&q_1=3&method=pix"
                          "q_01=2&q_1=3&method=credit"
                          "q_1=1&q_2=0&invalid_q=1&method=debit"]]
             (let [form (request/parse-params text)
                   partial (into {} (map (juxt :id identity)
                                        (products/fetch-ids tx 1 (keys (sale/quantities form)))))]
               (check (str "seleção mantém validação: " text)
                          (sale/build form catalog context)
                          (sale/build form partial context)))))))
      (finally (pg/close! db)))))
