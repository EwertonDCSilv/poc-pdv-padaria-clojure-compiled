;; bakery.observability.metrics — métricas do processo web no formato texto do Prometheus.
;;
;; Contadores e histograma vivem num atom do processo. O servidor é
;; single-thread, então não há disputa; com várias réplicas, cada uma expõe as
;; suas e o Prometheus soma. Os tempos ficam em microssegundos inteiros e só
;; viram segundos na exposição, para não acumular erro de ponto flutuante.
;;
;; O relógio é java.time.Instant pela ponte JVM: o runtime nativo não tem
;; relógio e System/nanoTime não está entre os membros suportados (E0141).
;; Instant não é monotônico; um ajuste de relógio durante uma requisição pode
;; distorcer aquela medida.
(ns bakery.observability.metrics
  (:require [clojure.string :as str])
  (:import (java.time Instant)))

(defn now-us
  "Instante atual em microssegundos desde a época Unix."
  []
  (let [i (Instant/now)]
    (+ (* (.getEpochSecond i) 1000000) (quot (.getNano i) 1000))))

(def us-limits
  "Limites superiores dos baldes do histograma de duração, em µs."
  [5000 10000 25000 50000 100000 250000 500000 1000000 2500000])

(def ^:private limit-labels
  ["0.005" "0.01" "0.025" "0.05" "0.1" "0.25" "0.5" "1" "2.5"])

(defn blank
  "Estado inicial das métricas."
  []
  {:requests {} :buckets (vec (repeat (count us-limits) 0)) :sum-us 0 :n 0})

(def ^:private state (atom (blank)))

(defn record
  "Estado `m` com mais uma requisição de `route` (padrão, como
  \"/register/sales/:id\"), `method` e `status`, que levou `us` microssegundos.
  Os baldes são cumulativos, como o Prometheus espera."
  [m route method status us]
  (-> m
      (update-in [:requests [route method status]] (fnil inc 0))
      (update :buckets (fn [bs] (mapv (fn [b limit] (if (<= us limit) (inc b) b)) bs us-limits)))
      (update :sum-us + us)
      (update :n inc)))

(defn observe!
  "Registra uma requisição no estado do processo."
  [route method status us]
  (swap! state record route method status us))

(defn- seconds
  "Microssegundos inteiros como segundos decimais: 1500 -> \"0.001500\"."
  [us]
  (let [s (quot us 1000000)]
    (str s "." (format "%06d" (- us (* s 1000000))))))

(defn- label
  "Valor de rótulo escapado (aspas, barra invertida e quebra de linha)."
  [v]
  (-> (str v) (str/replace "\\" "\\\\") (str/replace "\"" "\\\"") (str/replace "\n" "\\n")))

(defn- request-lines
  [requests]
  (map (fn [[[route method status] n]]
         (str "bakery_http_requests_total{route=\"" (label route) "\",method=\"" (label method)
              "\",status=\"" status "\"} " n))
       (sort-by (fn [[k _]] (str k)) requests)))

(defn- duration-lines
  [{:keys [buckets sum-us n]}]
  (concat (map (fn [rot b] (str "bakery_http_duration_seconds_bucket{le=\"" rot "\"} " b))
               limit-labels buckets)
          [(str "bakery_http_duration_seconds_bucket{le=\"+Inf\"} " n)
           (str "bakery_http_duration_seconds_sum " (seconds sum-us))
           (str "bakery_http_duration_seconds_count " n)]))

(defn- gauge-lines
  "Medidores lidos na hora da coleta: [[nome ajuda valor]]."
  [gauges]
  (mapcat (fn [[name help value kind]]
            [(str "# HELP " name " " help) (str "# TYPE " name " " (or kind "gauge")) (str name " " value)])
          gauges))

(defn text
  "Exposição completa de `m` mais os `gauges` ([[nome ajuda valor]])."
  [m gauges]
  (str (str/join "\n"
                 (concat ["# HELP bakery_http_requests_total Requisições HTTP atendidas, por rota, método e status."
                          "# TYPE bakery_http_requests_total counter"]
                         (request-lines (:requests m))
                         ["# HELP bakery_http_duration_seconds Tempo de atendimento das requisições."
                          "# TYPE bakery_http_duration_seconds histogram"]
                         (duration-lines m)
                         (gauge-lines gauges)))
       "\n"))

(defn current
  "Estado atual das métricas do processo."
  []
  @state)
