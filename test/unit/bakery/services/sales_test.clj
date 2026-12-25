;; bakery.services.sales-test — testes unitários de bakery.services.sales:
;; as partes sem banco (permissão de cancelar e evento Kafka).
(ns bakery.services.sales-test
  (:require [bakery.util.json :as json]
            [bakery.services.sales :as sales]
            [bakery.test-support :refer [check]]))

(defn- test-cancellation []
  (let [admin {:role "admin"}
        clerk {:role "clerk"}]
    (check "PIX pendente: qualquer pessoa no caixa cancela" [true true]
               [(sales/can-cancel? clerk {:status "PENDING"}) (sales/can-cancel? admin {:status "PENDING"})])
    (check "venda paga: só admin cancela" [false true]
               [(sales/can-cancel? clerk {:status "PAID"}) (sales/can-cancel? admin {:status "PAID"})])
    (check "venda cancelada não se cancela de novo" false
               (sales/can-cancel? admin {:status "CANCELLED"}))))

(defn- test-event []
  (let [v {:store_id 2 :status "PAID" :method "debit" :total "9.00" :cpf "52998224725"
           :items [{:product_id 1 :name "Pão" :quantity 10 :unit_price "0.90"}]}
        e (json/parse (sales/event "SALE_RECORDED" 7 v))]
    (check "evento leva venda, loja, total e itens" ["SALE_RECORDED" 7 2 "9.00" 1]
               [(:kind e) (:sale e) (:store_id e) (:total e) (count (:items e))])
    (check "CPF não sai no evento, só a indicação" [true false]
               [(:receipt_cpf e) (contains? e :cpf)])
    (check "descontos ausentes viram zero" ["0.00" "0.00"]
               [(:promotion_discount e) (get-in e [:items 0 :discount])])))

(defn run-tests
  "Executa os testes de bakery.services.sales."
  []
  (test-cancellation)
  (test-event))
