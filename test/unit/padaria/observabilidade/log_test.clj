;; padaria.observabilidade.log-test — testes unitários de padaria.log.
(ns padaria.observabilidade.log-test
  (:require [padaria.util.json :as json]
            [padaria.observabilidade.log :as plog]
            [padaria.teste :refer [verificar]]))

(defn- testar-log []
  (let [l (json/ler (plog/linha "padaria-tarefas" "outbox.entregue" {:mensagem_id 7 :trace_id "abc"}))]
    (verificar "log JSON com serviço, evento e campos" ["padaria-tarefas" "outbox.entregue" 7 "abc"]
               ((juxt :servico :evento :mensagem_id :trace_id) l))
    (verificar "timestamp ISO-8601 em UTC" true (boolean (re-matches #"\d{4}-\d\d-\d\dT.*Z" (:timestamp l))))))

(defn testar
  "Executa os testes de padaria.log."
  []
  (testar-log))
