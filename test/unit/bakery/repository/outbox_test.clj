;; bakery.repository.outbox-test — testes unitários de bakery.repository.outbox.
(ns bakery.repository.outbox-test
  (:require [bakery.repository.outbox :as outbox]
            [bakery.test-support :refer [check]]))

(defn- test-outbox []
  (check "recuo exponencial limitado a 5 min" [2 4 64 300 300] (mapv outbox/wait-seconds [1 2 6 9 50])))

(defn run-tests
  "Executa os testes de bakery.repository.outbox."
  []
  (test-outbox))
