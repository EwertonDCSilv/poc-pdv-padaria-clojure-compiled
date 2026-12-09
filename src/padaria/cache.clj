;; padaria.cache — cache em memória com prazo de validade (TTL) num atom.
;;
;; O servidor é single-thread, então o atom serve de memória do processo sem
;; disputa. `consultar` é puro (recebe o mapa e o instante) para ser testável;
;; `buscar!` aplica-o ao atom global com o relógio do sistema (java.time).
(ns padaria.cache
  (:import (java.time Instant)))

(def ^:private entradas (atom {}))

(defn consultar
  "Procura `chave` em `cache` no instante `agora` (ms). Se ausente ou vencida,
  calcula (f) e guarda por `ttl` ms. Devolve {:valor v :cache c :novo? b}."
  [cache chave agora ttl f]
  (let [e (get cache chave)]
    (if (and e (< agora (:expira e)))
      {:valor (:valor e) :cache cache :novo? false}
      (let [v (f)]
        {:valor v :cache (assoc cache chave {:valor v :expira (+ agora ttl)}) :novo? true}))))

(defn buscar!
  "Valor de `chave` no cache do processo, recalculado por (f) a cada `ttl` ms."
  [chave ttl f]
  (let [r (consultar @entradas chave (.toEpochMilli (Instant/now)) ttl f)]
    (when (:novo? r)
      (reset! entradas (:cache r)))
    (:valor r)))
