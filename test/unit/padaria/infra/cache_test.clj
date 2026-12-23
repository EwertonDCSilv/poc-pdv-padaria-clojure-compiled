;; padaria.infra.cache-test — testes unitários de padaria.cache.
(ns padaria.infra.cache-test
  (:require [padaria.infra.cache :as cache]
            [padaria.teste :refer [verificar]]))

(defn- testar-cache []
  (let [k (cache/chave "teste" [:produtos "pão"] "1")]
    (verificar "chave Redis SHA-256 é determinística e limitada" [70 true false]
               [(count k) (= k (cache/chave "teste" [:produtos "pão"] "1"))
                (= k (cache/chave "teste" [:produtos "pão"] "2"))]))
  (let [r1 (cache/consultar {} :k 1000 500 (fn [] :v1))
        r2 (cache/consultar (:cache r1) :k 1400 500 (fn [] :v2))
        r3 (cache/consultar (:cache r1) :k 1500 500 (fn [] :v3))]
    (verificar "primeira consulta calcula" [:v1 true] [(:valor r1) (:novo? r1)])
    (verificar "dentro do prazo reaproveita" [:v1 false] [(:valor r2) (:novo? r2)])
    (verificar "vencido recalcula" [:v3 true] [(:valor r3) (:novo? r3)])))

(defn testar
  "Executa os testes de padaria.cache."
  []
  (testar-cache))
