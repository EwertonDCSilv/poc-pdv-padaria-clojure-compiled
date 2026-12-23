;; padaria.view.caixa-test — testes unitários de padaria.view.caixa.
(ns padaria.view.caixa-test
  (:require [clojure.string :as str]
            [padaria.teste :refer [verificar]]
            [padaria.view.caixa :as view]))

(defn- testar-views []
  (let [html (view/venda {:id 1 :nome "Bia" :papel "atendente"}
                         {:venda {:id 5 :status "PAGA" :forma_nome "Dinheiro" :operador "<b>Ana</b>" :criado_em "2026-12-09T18:00:00Z"
                                  :itens [{:nome "Pão <script>" :quantidade 2 :preco_unitario "0.90" :total "1.80"}]
                                  :subtotal "1.80" :desconto "0.00" :total "1.80" :recebido "2.00" :troco "0.20"}
                          :pix nil :pode_cancelar false})]
    (verificar "cupom escapa nomes" [false true]
               [(str/includes? html "Pão <script>") (str/includes? html "Pão &lt;script&gt;")])
    (verificar "cupom mostra troco" true (str/includes? html "Troco"))
    (verificar "sem permissão não mostra cancelar" false (str/includes? html "/cancelar"))))

(defn testar
  "Executa os testes de padaria.view.caixa."
  []
  (testar-views))
