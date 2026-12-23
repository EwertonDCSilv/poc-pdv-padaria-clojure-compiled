;; padaria.observabilidade.metricas — métricas do processo web no formato texto do Prometheus.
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
(ns padaria.observabilidade.metricas
  (:require [clojure.string :as str])
  (:import (java.time Instant)))

(defn agora-us
  "Instante atual em microssegundos desde a época Unix."
  []
  (let [i (Instant/now)]
    (+ (* (.getEpochSecond i) 1000000) (quot (.getNano i) 1000))))

(def limites-us
  "Limites superiores dos baldes do histograma de duração, em µs."
  [5000 10000 25000 50000 100000 250000 500000 1000000 2500000])

(def ^:private rotulos-limites
  ["0.005" "0.01" "0.025" "0.05" "0.1" "0.25" "0.5" "1" "2.5"])

(defn vazio
  "Estado inicial das métricas."
  []
  {:requisicoes {} :baldes (vec (repeat (count limites-us) 0)) :soma-us 0 :n 0})

(def ^:private estado (atom (vazio)))

(defn registrar
  "Estado `m` com mais uma requisição de `rota` (padrão, como
  \"/caixa/vendas/:id\"), `metodo` e `status`, que levou `us` microssegundos.
  Os baldes são cumulativos, como o Prometheus espera."
  [m rota metodo status us]
  (-> m
      (update-in [:requisicoes [rota metodo status]] (fnil inc 0))
      (update :baldes (fn [bs] (mapv (fn [b limite] (if (<= us limite) (inc b) b)) bs limites-us)))
      (update :soma-us + us)
      (update :n inc)))

(defn observar!
  "Registra uma requisição no estado do processo."
  [rota metodo status us]
  (swap! estado registrar rota metodo status us))

(defn- segundos
  "Microssegundos inteiros como segundos decimais: 1500 -> \"0.001500\"."
  [us]
  (let [s (quot us 1000000)]
    (str s "." (format "%06d" (- us (* s 1000000))))))

(defn- rotulo
  "Valor de rótulo escapado (aspas, barra invertida e quebra de linha)."
  [v]
  (-> (str v) (str/replace "\\" "\\\\") (str/replace "\"" "\\\"") (str/replace "\n" "\\n")))

(defn- linhas-requisicoes
  [requisicoes]
  (map (fn [[[rota metodo status] n]]
         (str "padaria_http_requisicoes_total{rota=\"" (rotulo rota) "\",metodo=\"" (rotulo metodo)
              "\",status=\"" status "\"} " n))
       (sort-by (fn [[k _]] (str k)) requisicoes)))

(defn- linhas-duracao
  [{:keys [baldes soma-us n]}]
  (concat (map (fn [rot b] (str "padaria_http_duracao_segundos_bucket{le=\"" rot "\"} " b))
               rotulos-limites baldes)
          [(str "padaria_http_duracao_segundos_bucket{le=\"+Inf\"} " n)
           (str "padaria_http_duracao_segundos_sum " (segundos soma-us))
           (str "padaria_http_duracao_segundos_count " n)]))

(defn- linhas-medidores
  "Medidores lidos na hora da coleta: [[nome ajuda valor]]."
  [medidores]
  (mapcat (fn [[nome ajuda valor tipo]]
            [(str "# HELP " nome " " ajuda) (str "# TYPE " nome " " (or tipo "gauge")) (str nome " " valor)])
          medidores))

(defn texto
  "Exposição completa de `m` mais os `medidores` ([[nome ajuda valor]])."
  [m medidores]
  (str (str/join "\n"
                 (concat ["# HELP padaria_http_requisicoes_total Requisições HTTP atendidas, por rota, método e status."
                          "# TYPE padaria_http_requisicoes_total counter"]
                         (linhas-requisicoes (:requisicoes m))
                         ["# HELP padaria_http_duracao_segundos Tempo de atendimento das requisições."
                          "# TYPE padaria_http_duracao_segundos histogram"]
                         (linhas-duracao m)
                         (linhas-medidores medidores)))
       "\n"))

(defn atual
  "Estado atual das métricas do processo."
  []
  @estado)
