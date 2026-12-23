;; bakery.util.format-test — testes unitários de bakery.format.
(ns bakery.util.format-test
  (:require [clojure.string :as str]
            [bakery.util.format :as format]
            [bakery.test-support :refer [check]]))

(defn- test-dates []
  (check "soma de dias atravessa ano" ["2027-01-01" "2026-02-28"]
             [(format/add-days "2026-12-31" 1) (format/add-days "2026-03-01" -1)])
  (check "rótulos relativos" ["Hoje" "Amanhã" "Ontem" "sexta-feira, 11/12"]
             (mapv #(format/day-label "2026-12-09" %) ["2026-12-09" "2026-12-10" "2026-12-08" "2026-12-11"]))
  (check "data local para exibição" "10/12/2026 14:30" (format/local-date-time "2026-12-10T14:30")))

(defn- test-format []
  ;; NumberFormat pt-BR separa símbolo e valor com espaço não separável (U+00A0).
  (check "moeda pt-BR via NumberFormat" "R$ 1.234,50"
             (str/replace (format/currency "1234.5") " " " "))
  (check "data ISO em UTC vira horário de São Paulo" "09/12/2026 15:00"
             (format/date-time "2026-12-09T18:00:00Z"))
  (check "now-iso tem offset de São Paulo" true
             (boolean (re-matches #"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}-03:00" (format/now-iso)))))

(defn run-tests
  "Executa os testes de bakery.format."
  []
  (test-dates)
  (test-format))
