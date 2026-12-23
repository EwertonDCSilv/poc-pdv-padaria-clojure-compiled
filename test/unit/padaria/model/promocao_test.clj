;; padaria.model.promocao-test — testes unitários de padaria.model.promocao.
(ns padaria.model.promocao-test
  (:require [padaria.model.promocao :as promocao]
            [padaria.teste :refer [verificar]]))

(def ^:private leve3-pague2
  {:nome "Leve 3 sonhos, pague 2" :tipo "leve_pague" :produto_id 3 :leve 3 :pague 2})

(def ^:private paes-fim-do-dia
  {:nome "Pão do fim do dia" :tipo "horario" :categoria "Pães" :percentual "30.00" :hora_inicio 18 :hora_fim 20})

(defn- testar-validacao-promocao []
  (verificar "leve e pague válidos" {:tipo "leve_pague" :produto_id 3 :leve 3 :pague 2 :percentual nil}
             (select-keys (:promocao (promocao/validar {:nome "L3P2" :tipo "leve_pague" :produto_id "3"
                                                         :leve "3" :pague "2" :percentual "10"}))
                          [:tipo :produto_id :leve :pague :percentual]))
  (verificar "pague precisa ser menor que leve" #{:pague}
             (into #{} (keys (:erros (promocao/validar {:nome "X" :tipo "leve_pague" :produto_id "3" :leve "2" :pague "2"})))))
  (verificar "horário exige percentual e faixa válida" #{:percentual :hora_fim}
             (into #{} (keys (:erros (promocao/validar {:nome "X" :tipo "horario" :percentual "95"
                                                   :hora_inicio "18" :hora_fim "18"})))))
  (verificar "vigência com fim antes do início" #{:fim}
             (into #{} (keys (:erros (promocao/validar {:nome "X" :tipo "horario" :percentual "10" :hora_inicio "6"
                                                   :hora_fim "9" :inicio "2026-12-10" :fim "2026-12-01"})))))
  (verificar "descreve as regras" ["Leve 3, pague 2" "30% das 18h às 20h" "12,5% das 6h às 9h"]
             [(promocao/descrever leve3-pague2) (promocao/descrever paes-fim-do-dia)
              (promocao/descrever {:tipo "horario" :percentual "12.50" :hora_inicio 6 :hora_fim 9})]))

(defn- testar-vigencia []
  (verificar "horário: início inclusivo, fim exclusivo" [false true true false]
             (mapv #(promocao/vigente? paes-fim-do-dia "2026-12-10" %) [17 18 19 20]))
  (verificar "datas de vigência inclusivas" [false true true false]
             (mapv #(promocao/vigente? (assoc leve3-pague2 :inicio "2026-12-10" :fim "2026-12-11") % 9)
                   ["2026-12-09" "2026-12-10" "2026-12-11" "2026-12-12"]))
  (verificar "promoção desativada não vale" false
             (promocao/vigente? (assoc leve3-pague2 :ativa false) "2026-12-10" 9)))

(defn testar
  "Executa os testes de padaria.model.promocao."
  []
  (testar-validacao-promocao)
  (testar-vigencia))
