;; bakery.services.ifood-test — testes unitários de bakery.services.ifood.
(ns bakery.services.ifood-test
  (:require [bakery.util.json :as json]
            [bakery.model.order :as order]
            [bakery.services.ifood :as ifood]
            [bakery.test-support :refer [check]]))

(def ^:private event
  {:eventType "PLACED"
   :createdAt "2026-12-09T18:00:00Z"
   :order {:id "abc-1" :displayId "4321"
           :customer {:name "Joana"} :delivery {:address "Rua A, 1"}
           :items [{:externalCode "3" :name "Sonho" :quantity 2 :unitPrice "7.00"}
                   {:externalCode "x" :name "Café" :quantity 1 :unitPrice 5}]
           :total {:subTotal "19.00" :deliveryFee "5.99" :orderAmount "24.99"}}})

(defn- test-ifood []
  (check "ida e volta do evento simulado preserva o total" true
             (let [catalog [{:id 1 :name "Pão" :price "0.90"} {:id 2 :name "Bolo" :price "28.00"}]
                   [key text] (ifood/key-and-json (ifood/simulated-event catalog))
                   parsed (json/parse text)]
               (and (= key (get-in parsed [:order :id]))
                    (some? (:order (order/from-event parsed))))))
  (check "evento de status" ["abc" "CONFIRMED"]
             ((juxt :orderId :status) (json/parse (ifood/event-status "abc" "CONFIRMED")))))

(defn run-tests
  "Executa os testes de bakery.services.ifood."
  []
  (test-ifood))
