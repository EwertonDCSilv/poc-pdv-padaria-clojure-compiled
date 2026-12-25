;; bakery.http.router — roteamento por método e segmentos de caminho.
;;
;; Uma rota é [metodo padrao handler acesso?]; o padrão é um vetor de segmentos
;; em que strings casam literalmente e keywords capturam o segmento em :params.
;; Exemplo: [:get ["produtos" :id "editar"] editar :logged].
(ns bakery.http.router
  (:require [clojure.string :as str]))

(defn segments
  "Segmentos não vazios de `uri`: \"/products/3/\" -> [\"produtos\" \"3\"]."
  [uri]
  (vec (remove str/blank? (str/split uri #"/"))))

(defn match
  "Mapa de parâmetros quando `default` casa com `secs`, senão nil."
  [default secs]
  (when (= (count default) (count secs))
    (loop [ps default
           ss secs
           params {}]
      (cond
        (empty? ps) params
        (keyword? (first ps)) (recur (rest ps) (rest ss) (assoc params (first ps) (first ss)))
        (= (first ps) (first ss)) (recur (rest ps) (rest ss) params)
        :else nil))))

(defn route
  "Primeira rota de `routes` que casa com `method` e `uri`:
  {:handler f :params {...} :access a :default p}, ou nil. O padrão serve de
  rótulo de rota nas métricas."
  [routes method uri]
  (let [secs (segments uri)]
    (loop [rs routes]
      (when-let [[m default handler access] (first rs)]
        (let [params (when (= m method) (match default secs))]
          (if params
            {:handler handler :params params :access access :default default}
            (recur (rest rs))))))))

(defn label
  "Padrão de rota como texto: [\"register\" \"sales\" :id] -> \"/register/sales/:id\"."
  [default]
  (str "/" (str/join "/" (map str default))))
