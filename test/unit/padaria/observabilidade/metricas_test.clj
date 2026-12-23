;; padaria.observabilidade.metricas-test — testes unitários de padaria.metricas.
(ns padaria.observabilidade.metricas-test
  (:require [clojure.string :as str]
            [padaria.observabilidade.metricas :as metricas]
            [padaria.teste :refer [verificar]]))

(defn- testar-metricas []
  (let [m (-> (metricas/vazio)
              (metricas/registrar "/caixa" "get" 200 3000)
              (metricas/registrar "/caixa" "get" 200 70000)
              (metricas/registrar "/login" "post" 401 1500000))
        t (metricas/texto m [["padaria_caixas_abertos" "Caixas abertos agora." 2]])]
    (verificar "contador por rota, método e status" true
               (str/includes? t "padaria_http_requisicoes_total{rota=\"/caixa\",metodo=\"get\",status=\"200\"} 2"))
    (verificar "baldes cumulativos" ["{le=\"0.005\"} 1" "{le=\"0.1\"} 2" "{le=\"2.5\"} 3" "{le=\"+Inf\"} 3"]
               (mapv #(re-find (re-pattern (str "\\{le=\"" % "\"\\} \\d+")) t) ["0\\.005" "0\\.1" "2\\.5" "\\+Inf"]))
    (verificar "soma em segundos sem ponto flutuante" true
               (str/includes? t "padaria_http_duracao_segundos_sum 1.573000"))
    (verificar "medidor com HELP e TYPE" true
               (str/includes? t "# TYPE padaria_caixas_abertos gauge\npadaria_caixas_abertos 2"))))

(defn testar
  "Executa os testes de padaria.metricas."
  []
  (testar-metricas))
