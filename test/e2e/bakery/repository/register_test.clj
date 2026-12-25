;; bakery.repository.register-test — e2e de bakery.repository.register. PostgreSQL real: lock do caixa aberto.
(ns bakery.repository.register-test
  (:require [bakery.db.postgres :as pg]
            [bakery.repository.register :as registers]
            [bakery.test-support :refer [check]])
  (:import (java.util UUID)))

(defn- test-lock [cfg]
  (let [a (pg/create cfg) b (pg/create cfg)
        store (:id (pg/query-one a "SELECT min(id) AS id FROM stores" []))
        terminal (:id (pg/query-one a "INSERT INTO terminals (store_id, name) VALUES (?, ?) RETURNING id"
                                      [store (str "cache-" (subs (str (UUID/randomUUID)) 0 12))]))
        id (registers/open! a terminal nil "0.00")]
    (try
      (pg/transaction a
                    (fn [tx]
                      (registers/hold-open! tx id)
                      (check "lock impede alteração concorrente do caixa" :locked
                                 (try
                                   (pg/transaction b
                                                 (fn [other]
                                                   (pg/run-script! other "SET LOCAL lock_timeout = '100ms'")
                                                   (registers/hold-open! other id)))
                                   :improper
                                   (catch Exception e
                                     (if (= "55P03" (.getSQLState e)) :locked :other-error))))))
      (check "lock libera ao terminar transação" id
                 (:id (pg/transaction b #(registers/hold-open! % id))))
      (finally
        (pg/run! a "DELETE FROM registers WHERE id = ?" [id])
        (pg/run! a "DELETE FROM terminals WHERE id = ?" [terminal])
        (pg/close! a) (pg/close! b)))))

(defn run-tests
  "Executa os testes e2e de bakery.repository.register com a configuração `cfg`."
  [cfg]
  (test-lock cfg))
