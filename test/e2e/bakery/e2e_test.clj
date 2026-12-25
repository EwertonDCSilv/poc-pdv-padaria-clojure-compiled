;; bakery.e2e-test — executa os testes e2e contra PostgreSQL e Redis reais.
;; Cada test/e2e/bakery/<caminho>_test.clj testa o namespace de mesmo caminho
;; em src/. Roda como binário nativo, sem callbacks Java. Cada execução usa
;; chaves, tabelas e terminais próprios e limpa o que criou. O fluxo HTTP de
;; ponta a ponta (web, worker, tarefas e Kafka) fica em scripts/smoke.sh.
;;
;; Sem argumentos roda todas as suítes; com nomes (ex.: `e2e-test
;; repository.products`), só as pedidas. As suítes que não usam o Redis
;; rodam sem ele.
(ns bakery.e2e-test
  (:require [bakery.infra.cache-test :as cache-test]
            [bakery.infra.config :as config]
            [bakery.db.migrations :as migrations]
            [bakery.db.postgres :as pg]
            [bakery.db.postgres-test :as db-postgres-test]
            [bakery.http.cache-test :as http-cache-test]
            [bakery.repository.register-test :as repository-register-test]
            [bakery.repository.products-test :as repository-products-test]
            [bakery.test-support :refer [finish]])
  (:import (java.util UUID)))

(def ^:private suites
  "[nome testar precisa-do-esquema?]. A seleção da venda usa tabelas TEMP e
  roda até num banco sem as migrações aplicadas por este binário."
  [["cache" cache-test/run-tests false]
   ["http.cache" http-cache-test/run-tests false]
   ["db.postgres" db-postgres-test/run-tests true]
   ["repository.register" repository-register-test/run-tests true]
   ["repository.products" repository-products-test/run-tests false]])

(let [requested (set *command-line-args*)
      chosen (filterv #(or (empty? requested) (contains? requested (first %))) suites)
      cfg (assoc (config/load-config) :cache-enabled true
                 :cache-prefix (str "bakery:test:" (UUID/randomUUID)))
      db (pg/create cfg)]
  (when (empty? chosen)
    (throw (ex-info (str "suíte e2e desconhecida; use: " (mapv first suites)) {:requested requested})))
  (try (when (some #(nth % 2) chosen) (migrations/apply! db))
       (finally (pg/close! db)))
  (doseq [[_ run-tests] chosen]
    (run-tests cfg))
  (when (pos? (finish)) (throw (ex-info "testes e2e falharam" {}))))
