;; padaria.pedidos-test — máquina de estados, evento iFood e JSON (Jackson).
(ns padaria.pedidos-test
  (:require [clojure.string :as str]
            [padaria.ifood :as ifood]
            [padaria.json :as json]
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

(defn- testar-json []
  (verificar "leitura: objeto, array, inteiro, fração e nulos"
             {:a [1 "dois" true nil] :b {:c "4.50"}}
             (json/ler "{\"a\":[1,\"dois\",true,null],\"b\":{\"c\":4.50}}"))
  (verificar "escrita com BigDecimal exato" "{\"preco\":4.50,\"tags\":[\"x\"]}"
             (json/escrever {:preco (json/decimal "4.50") :tags ["x"]}))
  (verificar "ida e volta do evento simulado preserva o total" true
             (let [catalogo [{:id 1 :nome "Pão" :preco "0.90"} {:id 2 :nome "Bolo" :preco "28.00"}]
                   [chave texto] (ifood/chave-e-json (ifood/evento-simulado catalogo))
                   lido (json/ler texto)]
               (and (= chave (get-in lido [:order :id]))
                    (some? (:pedido (pedido/de-evento lido))))))
  (verificar "JSON malformado lança exceção do Jackson" "JsonEOFException"
             (try (json/ler "{\"a\":")
                  "não lançou"
                  (catch Exception e (last (str/split (.getName (.getClass e)) #"\.")))))
  (verificar "evento de status" ["abc" "CONFIRMADO"]
             ((juxt :orderId :status) (json/ler (ifood/evento-status "abc" "CONFIRMADO")))))

(defn testar
  "Executa os casos de pedidos."
  []
  (testar-transicoes)
  (testar-evento)
  (testar-json))
