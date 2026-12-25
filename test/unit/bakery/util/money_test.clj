;; bakery.util.money-test — testes unitários de bakery.cash.
(ns bakery.util.money-test
  (:require [bakery.util.money :as d]
            [bakery.test-support :refer [check]]))

(defn- test-money []
  (check "normaliza vírgula e casas" ["4.50" "1234.00" nil] [(d/normalize "4,5") (d/normalize "1234") (d/normalize "1.234,50")])
  (check "soma exata sem erro de ponto flutuante" "0.30" (d/add "0.10" "0.20"))
  (check "soma sem argumentos é zero" "0.00" (d/add))
  (check "multiplica por quantidade" "10.80" (d/multiply "0.90" 12))
  (check "divide com HALF_UP e protege divisão por zero" ["3.33" "0.00"] [(d/divide "10" 3) (d/divide "10" 0)])
  (check "percentual com uma casa" ["33.3" "0.0"] [(d/percent "1" "3") (d/percent "1" "0")])
  (check "aplica percentual" ["1.80" "1.25"] [(d/apply-percent "18.00" "10") (d/apply-percent "10" "12,5")])
  (check "decimal com vírgula para CSV" "1234,50" (d/decimal-br "1234.5")))

(defn run-tests
  "Executa os testes de bakery.cash."
  []
  (test-money))
