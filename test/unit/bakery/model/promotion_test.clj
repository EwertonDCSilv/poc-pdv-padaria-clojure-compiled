;; bakery.model.promotion-test — testes unitários de bakery.model.promotion.
(ns bakery.model.promotion-test
  (:require [bakery.model.promotion :as promotion]
            [bakery.test-support :refer [check]]))

(def ^:private buy3-pay2
  {:name "Leve 3 sonhos, pague 2" :kind "buy_x_pay_y" :product_id 3 :buy 3 :pay 2})

(def ^:private end-of-day-breads
  {:name "Pão do fim do dia" :kind "hours" :category "Pães" :percent "30.00" :start_hour 18 :end_hour 20})

(defn- test-promotion-validation []
  (check "leve e pague válidos" {:kind "buy_x_pay_y" :product_id 3 :buy 3 :pay 2 :percent nil}
             (select-keys (:promotion (promotion/validate {:name "L3P2" :kind "buy_x_pay_y" :product_id "3"
                                                         :buy "3" :pay "2" :percent "10"}))
                          [:kind :product_id :buy :pay :percent]))
  (check "pague precisa ser menor que leve" #{:pay}
             (into #{} (keys (:errors (promotion/validate {:name "X" :kind "buy_x_pay_y" :product_id "3" :buy "2" :pay "2"})))))
  (check "horário exige percentual e faixa válida" #{:percent :end_hour}
             (into #{} (keys (:errors (promotion/validate {:name "X" :kind "hours" :percent "95"
                                                   :start_hour "18" :end_hour "18"})))))
  (check "vigência com fim antes do início" #{:ends_on}
             (into #{} (keys (:errors (promotion/validate {:name "X" :kind "hours" :percent "10" :start_hour "6"
                                                   :end_hour "9" :starts_on "2026-12-10" :ends_on "2026-12-01"})))))
  (check "descreve as regras" ["Leve 3, pague 2" "30% das 18h às 20h" "12,5% das 6h às 9h"]
             [(promotion/describe buy3-pay2) (promotion/describe end-of-day-breads)
              (promotion/describe {:kind "hours" :percent "12.50" :start_hour 6 :end_hour 9})]))

(defn- test-validity []
  (check "horário: início inclusivo, fim exclusivo" [false true true false]
             (mapv #(promotion/effective? end-of-day-breads "2026-12-10" %) [17 18 19 20]))
  (check "datas de vigência inclusivas" [false true true false]
             (mapv #(promotion/effective? (assoc buy3-pay2 :starts_on "2026-12-10" :ends_on "2026-12-11") % 9)
                   ["2026-12-09" "2026-12-10" "2026-12-11" "2026-12-12"]))
  (check "promoção desativada não vale" false
             (promotion/effective? (assoc buy3-pay2 :active false) "2026-12-10" 9)))

(defn run-tests
  "Executa os testes de bakery.model.promotion."
  []
  (test-promotion-validation)
  (test-validity))
