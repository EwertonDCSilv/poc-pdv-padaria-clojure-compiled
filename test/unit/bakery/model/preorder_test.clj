;; bakery.model.preorder-test — testes unitários de bakery.model.preorder.
(ns bakery.model.preorder-test
  (:require [clojure.string :as str]
            [bakery.util.format :as format]
            [bakery.model.preorder :as preorder]
            [bakery.test-support :refer [check]]))

(def ^:private now "2026-12-09T15:00")

(def ^:private valid
  {:customer " Maria " :phone "(11) 99999-0000" :email "Maria@Example.com" :description "Bolo 2 kg"
   :value "150,00" :deposit "50" :date "2026-12-10" :hour "14:30"})

(defn- test-validation []
  (check "encomenda válida normalizada"
             {:customer "Maria" :phone "(11) 99999-0000" :email "maria@example.com" :description "Bolo 2 kg"
              :value "150.00" :deposit "50.00" :pickup "2026-12-10T14:30" :note nil}
             (:preorder (preorder/validate valid now)))
  (check "sinal e e-mail são opcionais" ["0.00" nil]
             ((juxt :deposit :email) (:preorder (preorder/validate (assoc valid :deposit "" :email "") now))))
  (check "retirada no passado" "A retirada precisa ser no futuro."
             (get-in (preorder/validate (assoc valid :date "2026-12-09" :hour "14:59") now) [:errors :date]))
  (check "data inexistente" "Informe a data de retirada."
             (get-in (preorder/validate (assoc valid :date "2026-02-30") now) [:errors :date]))
  (check "sinal acima do valor" "O sinal não pode passar do valor."
             (get-in (preorder/validate (assoc valid :deposit "200") now) [:errors :deposit]))
  (check "campos obrigatórios" #{:customer :phone :description :value :date}
             (into #{} (keys (:errors (preorder/validate {} now)))))
  (check "formulário inválido devolve os campos" "Bolo 2 kg"
             (get-in (preorder/validate (assoc valid :value "x") now) [:fields :description])))

(defn- test-states []
  (check "transições permitidas" ["IN_PRODUCTION" "READY" "DELIVERED" "CANCELLED"]
             [(preorder/transition "SCHEDULED" "produce") (preorder/transition "IN_PRODUCTION" "ready")
              (preorder/transition "READY" "deliver") (preorder/transition "READY" "cancel")])
  (check "entregue não volta" [nil nil] [(preorder/transition "DELIVERED" "cancel") (preorder/transition "SCHEDULED" "deliver")])
  (check "ações por status" [["produce" "ready" "cancel"] []]
             [(preorder/possible-actions "SCHEDULED") (preorder/possible-actions "CANCELLED")])
  (check "todo status tem rótulo" ["Em produção" true]
             [(get preorder/status-labels "IN_PRODUCTION")
              (every? #(string? (get preorder/status-labels %)) preorder/valid-statuses)]))

(defn- test-agenda []
  (let [xs [{:id 1 :day "2026-12-11" :local_pickup "2026-12-11T09:00" :value "10.00"}
            {:id 2 :day "2026-12-10" :local_pickup "2026-12-10T16:00" :value "20.00"}
            {:id 3 :day "2026-12-10" :local_pickup "2026-12-10T08:00" :value "5.50"}]
        ag (preorder/agenda xs #(format/day-label "2026-12-10" %))]
    (check "dias em ordem cronológica" ["2026-12-10" "2026-12-11"] (mapv :day ag))
    (check "encomendas do dia por hora" [3 2] (mapv :id (:preorders (first ag))))
    (check "rótulos e total do dia" ["Hoje" "Amanhã" "25.50"] [(:label (first ag)) (:label (second ag)) (:total (first ag))])))

(defn- test-notices []
  (let [e (preorder/texts {:id 7 :customer "Maria" :description "Bolo" :local_pickup "2026-12-10T14:30"
                             :value "150.00" :deposit "50.00" :balance "100.00"})]
    (check "textos para exibição" ["10/12/2026 14:30" true] [(:pickup_text e) (str/includes? (:balance_text e) "100,00")])
    (check "multimétodo escolhe o aviso pelo status"
               ["Encomenda #7 confirmada" "Sua encomenda #7 está pronta" "Encomenda #7 cancelada" nil nil]
               (mapv #(:subject (preorder/customer-notice % e)) ["SCHEDULED" "READY" "CANCELLED" "IN_PRODUCTION" "DELIVERED"]))
    (check "aviso de pronta informa o saldo" true
               (str/includes? (:body (preorder/customer-notice "READY" e)) "100,00"))
    (check "lembrete da véspera" true (str/includes? (:body (preorder/reminder e)) "10/12/2026 14:30"))))

(defn- test-valid-date []
  (check "data válida" [true false false] (mapv preorder/valid-date? ["2024-02-29" "2026-02-29" "10/12/2026"])))

(defn run-tests
  "Executa os testes de bakery.model.preorder."
  []
  (test-validation)
  (test-states)
  (test-agenda)
  (test-notices)
  (test-valid-date))
