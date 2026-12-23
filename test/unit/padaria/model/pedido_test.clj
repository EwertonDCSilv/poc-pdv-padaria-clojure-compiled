;; padaria.model.pedido-test — testes unitários de padaria.model.pedido.
(ns padaria.model.pedido-test
  (:require [clojure.string :as str]
            [padaria.model.pedido :as pedido]
            [padaria.teste :refer [verificar]]))

(def ^:private evento
  {:eventType "PLACED"
   :createdAt "2026-12-09T18:00:00Z"
   :order {:id "abc-1" :displayId "4321"
           :customer {:name "Joana"} :delivery {:address "Rua A, 1"}
           :items [{:externalCode "3" :name "Sonho" :quantity 2 :unitPrice "7.00"}
                   {:externalCode "x" :name "Café" :quantity 1 :unitPrice 5}]
           :total {:subTotal "19.00" :deliveryFee "5.99" :orderAmount "24.99"}}})

(defn- testar-transicoes []
  (verificar "confirmar pedido recebido" "CONFIRMADO" (pedido/transicao "RECEBIDO" "confirmar"))
  (verificar "não entrega sem despachar" nil (pedido/transicao "CONFIRMADO" "entregar"))
  (verificar "cancelamento só antes do despacho" [ "CANCELADO" nil]
             [(pedido/transicao "CONFIRMADO" "cancelar") (pedido/transicao "DESPACHADO" "cancelar")])
  (verificar "ação desconhecida" nil (pedido/transicao "RECEBIDO" "apagar"))
  (verificar "ações de um pedido recebido" ["confirmar" "cancelar"] (pedido/acoes-possiveis "RECEBIDO"))
  (verificar "pedido entregue é final" [] (pedido/acoes-possiveis "ENTREGUE")))

(defn- testar-evento []
  (let [p (:pedido (pedido/de-evento evento))]
    (verificar "totais recalculados com BigDecimal" ["19.00" "5.99" "24.99"]
               [(:subtotal p) (:taxa-entrega p) (:total p)])
    (verificar "itens convertidos; código não numérico vira produto nil"
               [{:produto-id 3 :nome "Sonho" :quantidade 2 :preco-unitario "7.00"}
                {:produto-id nil :nome "Café" :quantidade 1 :preco-unitario "5.00"}]
               (:itens p))
    (verificar "cabeçalho do pedido" ["abc-1" "4321" "Joana" "Rua A, 1"]
               ((juxt :ifood-id :codigo :cliente :endereco) p)))
  (verificar "total divergente é rejeitado" true
             (str/includes? (first (:erros (pedido/de-evento (assoc-in evento [:order :total :orderAmount] "30.00"))))
                            "difere"))
  (verificar "erros acumulados do evento"
             ["eventType deve ser PLACED" "cliente ausente" "item 0: quantidade inválida"]
             (:erros (pedido/de-evento (-> evento
                                           (assoc :eventType "CANCELLED")
                                           (assoc-in [:order :customer :name] " ")
                                           (assoc-in [:order :items 0 :quantity] 0)))))
  (verificar "pedido sem itens" ["pedido sem itens"]
             (:erros (pedido/de-evento (assoc-in evento [:order :items] [])))))

(defn testar
  "Executa os testes de padaria.model.pedido."
  []
  (testar-transicoes)
  (testar-evento))
