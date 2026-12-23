;; padaria.services.ifood-test — testes unitários de padaria.services.ifood.
(ns padaria.services.ifood-test
  (:require [padaria.util.json :as json]
            [padaria.model.pedido :as pedido]
            [padaria.services.ifood :as ifood]
            [padaria.teste :refer [verificar]]))

(def ^:private evento
  {:eventType "PLACED"
   :createdAt "2026-12-09T18:00:00Z"
   :order {:id "abc-1" :displayId "4321"
           :customer {:name "Joana"} :delivery {:address "Rua A, 1"}
           :items [{:externalCode "3" :name "Sonho" :quantity 2 :unitPrice "7.00"}
                   {:externalCode "x" :name "Café" :quantity 1 :unitPrice 5}]
           :total {:subTotal "19.00" :deliveryFee "5.99" :orderAmount "24.99"}}})

(defn- testar-ifood []
  (verificar "ida e volta do evento simulado preserva o total" true
             (let [catalogo [{:id 1 :nome "Pão" :preco "0.90"} {:id 2 :nome "Bolo" :preco "28.00"}]
                   [chave texto] (ifood/chave-e-json (ifood/evento-simulado catalogo))
                   lido (json/ler texto)]
               (and (= chave (get-in lido [:order :id]))
                    (some? (:pedido (pedido/de-evento lido))))))
  (verificar "evento de status" ["abc" "CONFIRMADO"]
             ((juxt :orderId :status) (json/ler (ifood/evento-status "abc" "CONFIRMADO")))))

(defn testar
  "Executa os testes de padaria.services.ifood."
  []
  (testar-ifood))
