;; padaria.services.vendas-test — testes unitários de padaria.services.vendas:
;; as partes sem banco (permissão de cancelar e evento Kafka).
(ns padaria.services.vendas-test
  (:require [padaria.util.json :as json]
            [padaria.services.vendas :as vendas]
            [padaria.teste :refer [verificar]]))

(defn- testar-cancelamento []
  (let [admin {:papel "admin"}
        atendente {:papel "atendente"}]
    (verificar "PIX pendente: qualquer pessoa no caixa cancela" [true true]
               [(vendas/pode-cancelar? atendente {:status "PENDENTE"}) (vendas/pode-cancelar? admin {:status "PENDENTE"})])
    (verificar "venda paga: só admin cancela" [false true]
               [(vendas/pode-cancelar? atendente {:status "PAGA"}) (vendas/pode-cancelar? admin {:status "PAGA"})])
    (verificar "venda cancelada não se cancela de novo" false
               (vendas/pode-cancelar? admin {:status "CANCELADA"}))))

(defn- testar-evento []
  (let [v {:loja_id 2 :status "PAGA" :forma "debito" :total "9.00" :cpf "52998224725"
           :itens [{:produto_id 1 :nome "Pão" :quantidade 10 :preco_unitario "0.90"}]}
        e (json/ler (vendas/evento "VENDA_REGISTRADA" 7 v))]
    (verificar "evento leva venda, loja, total e itens" ["VENDA_REGISTRADA" 7 2 "9.00" 1]
               [(:tipo e) (:venda e) (:loja_id e) (:total e) (count (:itens e))])
    (verificar "CPF não sai no evento, só a indicação" [true false]
               [(:cpf_na_nota e) (contains? e :cpf)])
    (verificar "descontos ausentes viram zero" ["0.00" "0.00"]
               [(:desconto_promocoes e) (get-in e [:itens 0 :desconto])])))

(defn testar
  "Executa os testes de padaria.services.vendas."
  []
  (testar-cancelamento)
  (testar-evento))
