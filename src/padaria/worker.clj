;; padaria.worker — consumidor Kafka dos pedidos do iFood (binário separado).
;;
;; O servidor HTTP nativo é single-thread e bloqueia no accept, e a ponte JVM
;; não aceita callbacks nem threads; por isso o consumo roda num processo
;; próprio, num laço de poll. Garantia at-least-once: o commit dos offsets só
;; acontece depois que o lote inteiro foi gravado; um erro de banco encerra o
;; processo sem commit, e a gravação idempotente absorve o reprocessamento.
;;
;; Mensagem inválida -> tópico ifood.pedidos.dlq. Pedido novo -> evento
;; RECEBIDO em padaria.pedidos.status.
;; WORKER_MAX_CICLOS=n encerra após n polls de 1 s (útil em testes).
(ns padaria.worker
  (:require [padaria.infra.config :as config]
            [padaria.db.postgres :as pg]
            [padaria.infra.eventos :as eventos]
            [padaria.services.ifood :as ifood]
            [padaria.infra.kafka :as kafka]
            [padaria.observabilidade.log :as plog]
            [padaria.observabilidade.trace :as trace]))

(defn- log
  ([evento] (log evento {}))
  ([evento campos] (plog/emitir! "padaria-worker" evento campos)))

(defn- tratar!
  "Processa um registro e publica o desdobramento (status ou DLQ)."
  [db ev registro]
  (let [{:keys [resultado id pedido erros]} (ifood/processar! db registro)
        onde (cond-> {:particao (:particao registro) :offset (:offset registro)}
               (:traceparent registro) (assoc :trace_id (first (trace/ler-traceparent (:traceparent registro)))))]
    (case resultado
      :novo (do (log "pedido.gravado" (assoc onde :pedido_id id :codigo (:codigo pedido) :total (:total pedido)))
                (eventos/publicar! ev ifood/topico-status (:ifood-id pedido)
                                   (ifood/evento-status (:ifood-id pedido) "RECEBIDO")))
      :duplicado (log "pedido.duplicado" (assoc onde :ifood_id (:ifood-id pedido)))
      :invalido (do (log "mensagem.invalida" (assoc onde :erros (vec erros)))
                    (eventos/publicar! ev ifood/topico-dlq (:chave registro)
                                       (ifood/mensagem-dlq registro erros))))))

(defn- ciclos-maximos []
  (when-let [s (System/getenv "WORKER_MAX_CICLOS")]
    (Long/parseLong s)))

(defn -main
  []
  (let [cfg (config/carregar)
        db (pg/criar cfg)
        ev (eventos/criar (:kafka cfg))
        consumidor (kafka/consumidor (:kafka cfg) (:kafka-grupo cfg) ifood/topico-pedidos)
        limite (ciclos-maximos)]
    (log "worker.iniciado" {:topico ifood/topico-pedidos :kafka (:kafka cfg) :grupo (:kafka-grupo cfg)})
    (try
      (loop [ciclo 1]
        (let [registros (kafka/buscar! consumidor 1000)]
          (doseq [r registros]
            (tratar! db ev r))
          (when (seq registros)
            (kafka/confirmar! consumidor)))
        (when (or (nil? limite) (< ciclo limite))
          (recur (inc ciclo))))
      (finally
        (kafka/fechar! consumidor)
        (eventos/fechar! ev)
        (pg/fechar! db)
        (log "worker.encerrado")))))

(-main)
