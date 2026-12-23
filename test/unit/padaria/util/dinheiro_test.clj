;; padaria.util.dinheiro-test — testes unitários de padaria.dinheiro.
(ns padaria.util.dinheiro-test
  (:require [padaria.util.dinheiro :as d]
            [padaria.teste :refer [verificar]]))

(defn- testar-dinheiro []
  (verificar "normaliza vírgula e casas" ["4.50" "1234.00" nil] [(d/normalizar "4,5") (d/normalizar "1234") (d/normalizar "1.234,50")])
  (verificar "soma exata sem erro de ponto flutuante" "0.30" (d/somar "0.10" "0.20"))
  (verificar "soma sem argumentos é zero" "0.00" (d/somar))
  (verificar "multiplica por quantidade" "10.80" (d/multiplicar "0.90" 12))
  (verificar "divide com HALF_UP e protege divisão por zero" ["3.33" "0.00"] [(d/dividir "10" 3) (d/dividir "10" 0)])
  (verificar "percentual com uma casa" ["33.3" "0.0"] [(d/percentual "1" "3") (d/percentual "1" "0")])
  (verificar "aplica percentual" ["1.80" "1.25"] [(d/aplicar-percentual "18.00" "10") (d/aplicar-percentual "10" "12,5")])
  (verificar "decimal com vírgula para CSV" "1234,50" (d/decimal-br "1234.5")))

(defn testar
  "Executa os testes de padaria.dinheiro."
  []
  (testar-dinheiro))
