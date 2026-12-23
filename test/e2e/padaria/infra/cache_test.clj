;; padaria.infra.cache-test — e2e de padaria.cache. Redis real: ida e volta, compartilhamento, TTL e falha.
(ns padaria.infra.cache-test
  (:require [padaria.infra.cache :as cache]
            [padaria.teste :refer [verificar]])
  (:import (java.util.concurrent TimeUnit)))

(defn- testar-redis [cfg]
  (let [a (cache/criar cfg) b (cache/criar cfg)
        n (atom 0)
        calcular #(do (swap! n inc) {:valor "ação" :n 7 :ativo false :vazio nil})
        ler #(cache/buscar! % :compartilhado "1" 1000 calcular (fn [_] true))]
    (try
      (verificar "Redis round-trip preserva dados" (calcular) (ler a))
      (let [antes @n]
        (verificar "segundo cliente compartilha entrada" (ler a) (ler b))
        (verificar "acerto não consulta origem" antes @n))
      (verificar "houve acerto real no segundo cliente" 1 (:acertos @(:contadores b)))
      (let [f #(cache/buscar! a :ttl "1" 30 (fn [] (swap! n inc)) (fn [_] true))
            x (f)]
        (.sleep TimeUnit/MILLISECONDS 60)
        (verificar "Redis expira pelo TTL" (inc x) (f)))
      (cache/buscar! a :nulo "1" 1000 (fn [] nil) (fn [_] true))
      (verificar "nil em cache não é miss" nil
                 (cache/buscar! b :nulo "1" 1000 (fn [] :indevido) (fn [_] true)))
      (finally (cache/fechar! a) (cache/fechar! b)))))

(defn- testar-falha [cfg]
  (let [c (cache/criar (assoc cfg :redis-url "redis://127.0.0.1:1/0"))
        n (atom 0)]
    (try
      (verificar "Redis indisponível consulta origem" 1
                 (cache/buscar! c :falha "1" 1000 #(swap! n inc) (fn [_] true)))
      (verificar "falha abre intervalo sem reconectar" false (boolean (cache/ativo? c)))
      (verificar "cálculo com erro propaga uma vez" :erro
                 (try (cache/buscar! c :falha "1" 1000
                                    #(do (swap! n inc) (throw (ex-info "erro da origem" {}))) (fn [_] true))
                      :indevido (catch Exception _ :erro)))
      (verificar "origem não é executada em duplicidade" 2 @n)
      (finally (cache/fechar! c)))))

(defn testar
  "Executa os testes e2e de padaria.infra.cache com a configuração `cfg`."
  [cfg]
  (testar-redis cfg)
  (testar-falha cfg))
