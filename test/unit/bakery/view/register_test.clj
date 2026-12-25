;; bakery.view.register-test — testes unitários de bakery.view.register.
(ns bakery.view.register-test
  (:require [clojure.string :as str]
            [bakery.test-support :refer [check]]
            [bakery.view.register :as view]))

(defn- test-views []
  (let [html (view/sale {:id 1 :name "Bia" :role "clerk"}
                         {:sale {:id 5 :status "PAID" :method_name "Dinheiro" :operator "<b>Ana</b>" :created_at "2026-12-09T18:00:00Z"
                                  :items [{:name "Pão <script>" :quantity 2 :unit_price "0.90" :total "1.80"}]
                                  :subtotal "1.80" :discount "0.00" :total "1.80" :received "2.00" :change_due "0.20"}
                          :pix nil :can_cancel false})]
    (check "cupom escapa nomes" [false true]
               [(str/includes? html "Pão <script>") (str/includes? html "Pão &lt;script&gt;")])
    (check "cupom mostra troco" true (str/includes? html "Troco"))
    (check "sem permissão não mostra cancelar" false (str/includes? html "/cancel"))))

(defn run-tests
  "Executa os testes de bakery.view.register."
  []
  (test-views))
