;; bakery.infra.cache-test — e2e de bakery.cache. Redis real: ida e volta, compartilhamento, TTL e falha.
(ns bakery.infra.cache-test
  (:require [bakery.infra.cache :as cache]
            [bakery.test-support :refer [check]])
  (:import (java.util.concurrent TimeUnit)))

(defn- test-redis [cfg]
  (let [a (cache/create cfg) b (cache/create cfg)
        n (atom 0)
        compute #(do (swap! n inc) {:value "ação" :n 7 :active false :blank nil})
        parse #(cache/fetch! % :shared "1" 1000 compute (fn [_] true))]
    (try
      (check "Redis round-trip preserva dados" (compute) (parse a))
      (let [before @n]
        (check "segundo cliente compartilha entrada" (parse a) (parse b))
        (check "acerto não consulta origem" before @n))
      (check "houve acerto real no segundo cliente" 1 (:hits @(:counters b)))
      (let [f #(cache/fetch! a :ttl "1" 30 (fn [] (swap! n inc)) (fn [_] true))
            x (f)]
        (.sleep TimeUnit/MILLISECONDS 60)
        (check "Redis expira pelo TTL" (inc x) (f)))
      (cache/fetch! a :null "1" 1000 (fn [] nil) (fn [_] true))
      (check "nil em cache não é miss" nil
                 (cache/fetch! b :null "1" 1000 (fn [] :improper) (fn [_] true)))
      (finally (cache/close! a) (cache/close! b)))))

(defn- test-failure [cfg]
  (let [c (cache/create (assoc cfg :redis-url "redis://127.0.0.1:1/0"))
        n (atom 0)]
    (try
      (check "Redis indisponível consulta origem" 1
                 (cache/fetch! c :failure "1" 1000 #(swap! n inc) (fn [_] true)))
      (check "falha abre intervalo sem reconectar" false (boolean (cache/active? c)))
      (check "cálculo com erro propaga uma vez" :error
                 (try (cache/fetch! c :failure "1" 1000
                                    #(do (swap! n inc) (throw (ex-info "erro da origem" {}))) (fn [_] true))
                      :improper (catch Exception _ :error)))
      (check "origem não é executada em duplicidade" 2 @n)
      (finally (cache/close! c)))))

(defn run-tests
  "Executa os testes e2e de bakery.infra.cache com a configuração `cfg`."
  [cfg]
  (test-redis cfg)
  (test-failure cfg))
