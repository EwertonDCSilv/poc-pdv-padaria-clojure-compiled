;; bakery.model.order-test — testes unitários de bakery.model.order.
(ns bakery.model.order-test
  (:require [clojure.string :as str]
            [bakery.model.order :as order]
            [bakery.test-support :refer [check]]))

(def ^:private event
  {:eventType "PLACED"
   :createdAt "2026-12-09T18:00:00Z"
   :order {:id "abc-1" :displayId "4321"
           :customer {:name "Joana"} :delivery {:address "Rua A, 1"}
           :items [{:externalCode "3" :name "Sonho" :quantity 2 :unitPrice "7.00"}
                   {:externalCode "x" :name "Café" :quantity 1 :unitPrice 5}]
           :total {:subTotal "19.00" :deliveryFee "5.99" :orderAmount "24.99"}}})

(defn- test-transitions []
  (check "confirmar pedido recebido" "CONFIRMED" (order/transition "RECEIVED" "confirm"))
  (check "não entrega sem despachar" nil (order/transition "CONFIRMED" "deliver"))
  (check "cancelamento só antes do despacho" [ "CANCELLED" nil]
             [(order/transition "CONFIRMED" "cancel") (order/transition "DISPATCHED" "cancel")])
  (check "ação desconhecida" nil (order/transition "RECEIVED" "delete"))
  (check "ações de um pedido recebido" ["confirm" "cancel"] (order/possible-actions "RECEIVED"))
  (check "pedido entregue é final" [] (order/possible-actions "DELIVERED")))

(defn- test-event []
  (let [p (:order (order/from-event event))]
    (check "totais recalculados com BigDecimal" ["19.00" "5.99" "24.99"]
               [(:subtotal p) (:delivery-fee p) (:total p)])
    (check "itens convertidos; código não numérico vira produto nil"
               [{:product-id 3 :name "Sonho" :quantity 2 :unit-price "7.00"}
                {:product-id nil :name "Café" :quantity 1 :unit-price "5.00"}]
               (:items p))
    (check "cabeçalho do pedido" ["abc-1" "4321" "Joana" "Rua A, 1"]
               ((juxt :ifood-id :code :customer :address) p)))
  (check "total divergente é rejeitado" true
             (str/includes? (first (:errors (order/from-event (assoc-in event [:order :total :orderAmount] "30.00"))))
                            "difere"))
  (check "erros acumulados do evento"
             ["eventType deve ser PLACED" "cliente ausente" "item 0: quantidade inválida"]
             (:errors (order/from-event (-> event
                                           (assoc :eventType "CANCELLED")
                                           (assoc-in [:order :customer :name] " ")
                                           (assoc-in [:order :items 0 :quantity] 0)))))
  (check "pedido sem itens" ["pedido sem itens"]
             (:errors (order/from-event (assoc-in event [:order :items] [])))))

(defn run-tests
  "Executa os testes de bakery.model.order."
  []
  (test-transitions)
  (test-event))
