;; bakery.observability.log-test — testes unitários de bakery.log.
(ns bakery.observability.log-test
  (:require [bakery.util.json :as json]
            [bakery.observability.log :as plog]
            [bakery.test-support :refer [check]]))

(defn- test-log []
  (let [l (json/parse (plog/line "bakery-jobs" "outbox.delivered" {:message_id 7 :trace_id "abc"}))]
    (check "log JSON com serviço, evento e campos" ["bakery-jobs" "outbox.delivered" 7 "abc"]
               ((juxt :service :event :message_id :trace_id) l))
    (check "timestamp ISO-8601 em UTC" true (boolean (re-matches #"\d{4}-\d\d-\d\dT.*Z" (:timestamp l))))))

(defn run-tests
  "Executa os testes de bakery.log."
  []
  (test-log))
