;; bakery.worker — consumidor Kafka dos pedidos do iFood (binário separado).
;;
;; O servidor HTTP nativo é single-thread e bloqueia no accept, e a ponte JVM
;; não aceita callbacks nem threads; por isso o consumo roda num processo
;; próprio, num laço de poll. Garantia at-least-once: o commit dos offsets só
;; acontece depois que o lote inteiro foi gravado; um erro de banco encerra o
;; processo sem commit, e a gravação idempotente absorve o reprocessamento.
;;
;; Mensagem inválida -> tópico ifood.orders.dlq. Pedido novo -> evento
;; RECEBIDO em bakery.orders.status.
;; WORKER_MAX_CYCLES=n encerra após n polls de 1 s (útil em testes).
(ns bakery.worker
  (:require [bakery.infra.config :as config]
            [bakery.db.postgres :as pg]
            [bakery.infra.events :as events]
            [bakery.services.ifood :as ifood]
            [bakery.infra.kafka :as kafka]
            [bakery.observability.log :as plog]
            [bakery.observability.trace :as trace]))

(defn- log
  ([event] (log event {}))
  ([event fields] (plog/emit! "bakery-worker" event fields)))

(defn- handle!
  "Processa um registro e publica o desdobramento (status ou DLQ)."
  [db ev record]
  (let [{:keys [result id order errors]} (ifood/process! db record)
        where (cond-> {:partition (:partition record) :offset (:offset record)}
               (:traceparent record) (assoc :trace_id (first (trace/parse-traceparent (:traceparent record)))))]
    (case result
      :new (do (log "order.written" (assoc where :order_id id :code (:code order) :total (:total order)))
                (events/publish! ev ifood/topic-status (:ifood-id order)
                                   (ifood/event-status (:ifood-id order) "RECEIVED")))
      :duplicate (log "order.duplicate" (assoc where :ifood_id (:ifood-id order)))
      :invalid (do (log "message.invalid" (assoc where :errors (vec errors)))
                    (events/publish! ev ifood/topic-dlq (:key record)
                                       (ifood/dlq-message record errors))))))

(defn- max-cycles []
  (when-let [s (System/getenv "WORKER_MAX_CYCLES")]
    (Long/parseLong s)))

(defn -main
  []
  (let [cfg (config/load-config)
        db (pg/create cfg)
        ev (events/create (:kafka cfg))
        consumer (kafka/consumer (:kafka cfg) (:kafka-group cfg) ifood/topic-orders)
        limit (max-cycles)]
    (log "worker.started" {:topic ifood/topic-orders :kafka (:kafka cfg) :group (:kafka-group cfg)})
    (try
      (loop [cycle 1]
        (let [records (kafka/fetch! consumer 1000)]
          (doseq [r records]
            (handle! db ev r))
          (when (seq records)
            (kafka/confirm! consumer)))
        (when (or (nil? limit) (< cycle limit))
          (recur (inc cycle))))
      (finally
        (kafka/close! consumer)
        (events/close! ev)
        (pg/close! db)
        (log "worker.finished")))))

(-main)
