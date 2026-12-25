;; bakery.db.postgres-test — e2e de bakery.db.postgres. PostgreSQL real: versão do cache pelo snapshot MVCC.
(ns bakery.db.postgres-test
  (:require [clojure.string :as str]
            [bakery.db.postgres :as pg]
            [bakery.test-support :refer [check]])
  (:import (java.util UUID)))

(defn- sql-value [db table id]
  (:value (pg/query-one db (str "SELECT value FROM " table " WHERE id = ?") [id])))

(defn- test-database [cfg]
  (let [a (pg/create cfg) b (pg/create cfg)
        table (str "cache_test_" (str/replace (str (UUID/randomUUID)) "-" ""))
        n (atom 0)
        parse #(pg/with-cache b [:test table] 30000
                          (fn [] (swap! n inc) (sql-value b table 1)))]
    (try
      (pg/run-script! a (str "CREATE TABLE " table " (id int PRIMARY KEY, value text);"
                                  " INSERT INTO " table " VALUES (1, 'before'), (2, 'other')"))
      (check "primeira consulta busca SQL" "before" (parse))
      (check "consulta seguinte reaproveita SQL" "before" (parse))
      (check "SQL executou só uma vez" 1 @n)
      (pg/run! a (str "UPDATE " table " SET value = 'after' WHERE id = 1") [])
      (check "UPDATE por outra conexão invalida imediatamente" "after" (parse))
      (try
        (pg/transaction a
                      (fn [tx]
                        (pg/transaction tx #(pg/run! % (str "UPDATE " table " SET value = 'rollback' WHERE id = 1") []))
                        (check "transação lê sua escrita sem cache" "rollback"
                                   (pg/with-cache tx [:test table] 30000 #(sql-value tx table 1)))
                        (throw (ex-info "rollback intencional" {}))))
        (catch Exception _ nil))
      (check "transação interna não fez commit antecipado" "after" (sql-value b table 1))
      (check "rollback não contamina cache" "after" (parse))
      ;; O xid menor continua aberto enquanto o maior faz commit. Um MAX(id)
      ;; não detectaria o commit posterior do menor; o snapshot detecta.
      (pg/transaction a
                    (fn [tx]
                      (pg/run! tx (str "UPDATE " table " SET value = 'late-commit' WHERE id = 1") [])
                      (pg/run! b (str "UPDATE " table " SET value = 'largest' WHERE id = 2") [])
                      (check "escrita não confirmada permanece invisível" "after" (parse))))
      (check "commits fora de ordem invalidam o cache" "late-commit" (parse))
      (finally
        (pg/run-script! a (str "DROP TABLE IF EXISTS " table))
        (pg/close! a) (pg/close! b)))))

(defn run-tests
  "Executa os testes e2e de bakery.db.postgres com a configuração `cfg`."
  [cfg]
  (test-database cfg))
