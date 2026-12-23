;; padaria.util.formato-test — testes unitários de padaria.formato.
(ns padaria.util.formato-test
  (:require [clojure.string :as str]
            [padaria.util.formato :as formato]
            [padaria.teste :refer [verificar]]))

(defn- testar-datas []
  (verificar "soma de dias atravessa ano" ["2027-01-01" "2026-02-28"]
             [(formato/somar-dias "2026-12-31" 1) (formato/somar-dias "2026-03-01" -1)])
  (verificar "rótulos relativos" ["Hoje" "Amanhã" "Ontem" "sexta-feira, 11/12"]
             (mapv #(formato/rotulo-dia "2026-12-09" %) ["2026-12-09" "2026-12-10" "2026-12-08" "2026-12-11"]))
  (verificar "data local para exibição" "10/12/2026 14:30" (formato/data-hora-local "2026-12-10T14:30")))

(defn- testar-formato []
  ;; NumberFormat pt-BR separa símbolo e valor com espaço não separável (U+00A0).
  (verificar "moeda pt-BR via NumberFormat" "R$ 1.234,50"
             (str/replace (formato/moeda "1234.5") " " " "))
  (verificar "data ISO em UTC vira horário de São Paulo" "09/12/2026 15:00"
             (formato/data-hora "2026-12-09T18:00:00Z"))
  (verificar "agora-iso tem offset de São Paulo" true
             (boolean (re-matches #"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}-03:00" (formato/agora-iso)))))

(defn testar
  "Executa os testes de padaria.formato."
  []
  (testar-datas)
  (testar-formato))
