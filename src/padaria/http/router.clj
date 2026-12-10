;; padaria.http.router — roteamento por método e segmentos de caminho.
;;
;; Uma rota é [metodo padrao handler acesso?]; o padrão é um vetor de segmentos
;; em que strings casam literalmente e keywords capturam o segmento em :params.
;; Exemplo: [:get ["produtos" :id "editar"] editar :logado].
(ns padaria.http.router
  (:require [clojure.string :as str]))

(defn segmentos
  "Segmentos não vazios de `uri`: \"/produtos/3/\" -> [\"produtos\" \"3\"]."
  [uri]
  (vec (remove str/blank? (str/split uri #"/"))))

(defn casar
  "Mapa de parâmetros quando `padrao` casa com `segs`, senão nil."
  [padrao segs]
  (when (= (count padrao) (count segs))
    (loop [ps padrao
           ss segs
           params {}]
      (cond
        (empty? ps) params
        (keyword? (first ps)) (recur (rest ps) (rest ss) (assoc params (first ps) (first ss)))
        (= (first ps) (first ss)) (recur (rest ps) (rest ss) params)
        :else nil))))

(defn rotear
  "Primeira rota de `rotas` que casa com `metodo` e `uri`:
  {:handler f :params {...} :acesso a :padrao p}, ou nil. O padrão serve de
  rótulo de rota nas métricas."
  [rotas metodo uri]
  (let [segs (segmentos uri)]
    (loop [rs rotas]
      (when-let [[m padrao handler acesso] (first rs)]
        (let [params (when (= m metodo) (casar padrao segs))]
          (if params
            {:handler handler :params params :acesso acesso :padrao padrao}
            (recur (rest rs))))))))

(defn rotulo
  "Padrão de rota como texto: [\"caixa\" \"vendas\" :id] -> \"/caixa/vendas/:id\"."
  [padrao]
  (str "/" (str/join "/" (map str padrao))))
