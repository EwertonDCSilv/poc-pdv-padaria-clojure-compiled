;; padaria.repository.outbox-test — testes unitários de padaria.repository.outbox.
(ns padaria.repository.outbox-test
  (:require [padaria.repository.outbox :as outbox]
            [padaria.teste :refer [verificar]]))

(defn- testar-outbox []
  (verificar "recuo exponencial limitado a 5 min" [2 4 64 300 300] (mapv outbox/espera-segundos [1 2 6 9 50])))

(defn testar
  "Executa os testes de padaria.repository.outbox."
  []
  (testar-outbox))
