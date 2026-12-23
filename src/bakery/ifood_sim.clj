;; bakery.ifood-sim — simulador do gateway iFood: publica pedidos de teste no
;; tópico ifood.orders.
;;
;; Uso: ifood-sim [quantidade] [--invalid]
;;   quantidade  pedidos válidos a publicar (padrão 1)
;;   --invalid   publica também uma mensagem malformada (vai para a DLQ)
;; Os itens são sorteados dos produtos cadastrados (externalCode = id).
(ns bakery.ifood-sim
  (:require [bakery.infra.config :as config]
            [bakery.db.postgres :as pg]
            [bakery.infra.events :as events]
            [bakery.services.ifood :as ifood]
            [bakery.repository.stores :as stores]
            [bakery.repository.products :as products]))

(defn- quantity
  [args]
  (if-let [n (first (filter #(re-matches #"\d+" %) args))]
    (Long/parseLong n)
    1))

(defn- publish-valid!
  [ev catalog n]
  (dotimes [_ n]
    (let [event (ifood/simulated-event catalog)
          [key value] (ifood/key-and-json event)
          r (events/publish! ev ifood/topic-orders key value)]
      (println "publicado pedido" (get-in event [:order :displayId])
               "total" (str (get-in event [:order :total :orderAmount]))
               (str "p" (:partition r) "@" (:offset r))))))

(defn -main
  [args]
  (let [cfg (config/load-config)
        db (pg/create cfg)
        ev (events/create (:kafka cfg))
        catalog (filterv #(pos? (:stock %)) (products/list-all db (stores/hq-id db) ""))]
    (try
      (if (empty? catalog)
        (println "nenhum produto com estoque para sortear")
        (publish-valid! ev catalog (quantity args)))
      (when (some #(= "--invalid" %) args)
        (let [r (events/publish! ev ifood/topic-orders "invalid" "{\"eventType\":\"PLACED\",\"order\":{")]
          (println "publicada mensagem malformada" (str "p" (:partition r) "@" (:offset r)))))
      (finally
        (events/close! ev)
        (pg/close! db)))))

(-main *command-line-args*)
