;; bakery.observability.metrics-test — testes unitários de bakery.metrics.
(ns bakery.observability.metrics-test
  (:require [clojure.string :as str]
            [bakery.observability.metrics :as metrics]
            [bakery.test-support :refer [check]]))

(defn- test-metrics []
  (let [m (-> (metrics/blank)
              (metrics/record "/register" "get" 200 3000)
              (metrics/record "/register" "get" 200 70000)
              (metrics/record "/login" "post" 401 1500000))
        t (metrics/text m [["bakery_open_registers" "Caixas abertos agora." 2]])]
    (check "contador por rota, método e status" true
               (str/includes? t "bakery_http_requests_total{route=\"/register\",method=\"get\",status=\"200\"} 2"))
    (check "baldes cumulativos" ["{le=\"0.005\"} 1" "{le=\"0.1\"} 2" "{le=\"2.5\"} 3" "{le=\"+Inf\"} 3"]
               (mapv #(re-find (re-pattern (str "\\{le=\"" % "\"\\} \\d+")) t) ["0\\.005" "0\\.1" "2\\.5" "\\+Inf"]))
    (check "soma em segundos sem ponto flutuante" true
               (str/includes? t "bakery_http_duration_seconds_sum 1.573000"))
    (check "medidor com HELP e TYPE" true
               (str/includes? t "# TYPE bakery_open_registers gauge\nbakery_open_registers 2"))))

(defn run-tests
  "Executa os testes de bakery.metrics."
  []
  (test-metrics))
