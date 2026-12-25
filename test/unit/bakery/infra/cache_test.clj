;; bakery.infra.cache-test — testes unitários de bakery.cache.
(ns bakery.infra.cache-test
  (:require [bakery.infra.cache :as cache]
            [bakery.test-support :refer [check]]))

(defn- test-cache []
  (let [k (cache/key "test" [:products "pão"] "1")]
    (check "chave Redis SHA-256 é determinística e limitada" [69 true false]
               [(count k) (= k (cache/key "test" [:products "pão"] "1"))
                (= k (cache/key "test" [:products "pão"] "2"))]))
  (let [r1 (cache/query {} :k 1000 500 (fn [] :v1))
        r2 (cache/query (:cache r1) :k 1400 500 (fn [] :v2))
        r3 (cache/query (:cache r1) :k 1500 500 (fn [] :v3))]
    (check "primeira consulta calcula" [:v1 true] [(:value r1) (:new? r1)])
    (check "dentro do prazo reaproveita" [:v1 false] [(:value r2) (:new? r2)])
    (check "vencido recalcula" [:v3 true] [(:value r3) (:new? r3)])))

(defn run-tests
  "Executa os testes de bakery.cache."
  []
  (test-cache))
