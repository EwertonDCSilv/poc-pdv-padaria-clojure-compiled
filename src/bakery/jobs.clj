;; bakery.jobs — binário de tarefas em segundo plano (bakery-jobs).
;;
;; A cada ciclo (JOBS_INTERVAL_S, padrão 5 s):
;; 1. lembretes: e-mail da véspera para encomendas com retirada nas próximas
;;    24 h (uma vez por encomenda);
;; 2. tarefas diárias, uma vez por dia (tabela job_runs): alerta de
;;    estoque abaixo do mínimo (a partir de STOCK_ALERT_HOUR, padrão 7) e
;;    resumo do dia para o gerente (a partir de SUMMARY_HOUR, padrão 21);
;; 3. relay da outbox: entrega mensagens pendentes ao Kafka e ao SMTP, com
;;    recuo exponencial nas falhas.
;; Os canais de entrega implementam o protocolo Channel (defrecord por canal).
;; A ponte JVM não aceita callbacks nem threads, então o agendamento é este
;; laço com TimeUnit.sleep. JOBS_MAX_CYCLES=n encerra após n ciclos e
;; DAILY_JOBS=false desliga as tarefas diárias (testes).
(ns bakery.jobs
  (:require [clojure.string :as str]
            [bakery.infra.config :as config]
            [bakery.db.migrations :as migrations]
            [bakery.db.postgres :as pg]
            [bakery.infra.email :as email]
            [bakery.infra.events :as events]
            [bakery.util.format :as format]
            [bakery.observability.log :as plog]
            [bakery.model.preorder :as preorder]
            [bakery.services.reports :as reports]
            [bakery.repository.preorders :as preorders]
            [bakery.repository.stock :as stock]
            [bakery.repository.outbox :as outbox]
            [bakery.observability.trace :as trace])
  (:import (java.util.concurrent TimeUnit)))

(defn- log
  ([event] (log event {}))
  ([event fields] (plog/emit! "bakery-jobs" event fields)))

(defn- env-long
  [name default]
  (if-let [s (System/getenv name)] (Long/parseLong s) default))

;; ------------------------------------------------------------ canais

(defprotocol Channel
  (deliver! [channel message] "Entrega uma mensagem da outbox; lança em falha."))

(defrecord ChannelKafka [events]
  Channel
  (deliver! [_ m]
    (events/publish! events (:destination m) (:key m) (:content m)
                       {"traceparent" (:outgoing-traceparent m)})))

(defrecord ChannelEmail [session sender]
  Channel
  (deliver! [_ m]
    (email/send! session sender {:to (:destination m) :subject (:key m) :body (:content m)})))

(defn- error-text
  [e]
  (or (ex-message e) (.getMessage e) (str e)))

(defn- attempt!
  "Entrega `m` pelo canal do seu tipo e marca o resultado. Devolve :ok ou :failure.
  A entrega continua o trace da requisição que gravou a mensagem."
  [tx channels m]
  (trace/relay
   (:traceparent m) (:kind m) (:destination m)
   (fn [trace-id output]
     (let [fields (cond-> {:channel (:kind m) :message_id (:id m)} trace-id (assoc :trace_id trace-id))]
       (try
         (deliver! (get channels (:kind m)) (assoc m :outgoing-traceparent output))
         (outbox/mark-sent! tx (:id m))
         (log "outbox.delivered" fields)
         :ok
         (catch Exception e
           (log "outbox.failure" (assoc fields :attempts (inc (:attempts m)) :error (error-text e)))
           (outbox/mark-failure! tx m (error-text e))
           :failure))))))

(defn relay!
  "Entrega até 20 mensagens vencidas da outbox. Devolve {:ok n :failure n}."
  [db channels]
  (pg/transaction db (fn [tx]
                     (reduce (fn [acc m] (update acc (attempt! tx channels m) inc))
                             {:ok 0 :failure 0}
                             (outbox/reserve tx 20)))))

;; ------------------------------------------------------------ agenda

(defn- once-a-day!
  "Executa (f tx) se a `job` ainda não rodou no `day`, na mesma transação
  que registra a execução."
  [db job day f]
  (pg/transaction db (fn [tx]
                     (when (= 1 (pg/run! tx (str "INSERT INTO job_runs (job, day)"
                                                      " VALUES (?, CAST(? AS date)) ON CONFLICT DO NOTHING")
                                              [job day]))
                       (f tx)
                       (log "job.daily" {:job job :day day})))))

(defn- stock-alert!
  [tx manager]
  (let [low (stock/below-minimum tx nil)]
    (when (seq low)
      (outbox/email! tx manager (str "Estoque baixo: " (count low) " product(s)")
                     (str "Produtos abaixo do estoque mínimo:\n\n"
                          (str/join "\n" (map #(str "- " (:store %) " · " (:name %) ": " (:stock %) " (mínimo " (:minimum_stock %) ")")
                                              low)))))))

(defn- summary!
  [tx manager day]
  (let [{:keys [subject body]} (reports/day-summary tx day)]
    (outbox/email! tx manager subject body)))

(defn- reminders!
  "Enfileira o lembrete da véspera de cada encomenda que ainda não recebeu."
  [db]
  (doseq [e (preorders/to-remind db)]
    (pg/transaction db (fn [tx]
                       (let [{:keys [subject body]} (preorder/reminder (preorder/texts e))]
                         (outbox/email! tx (:email e) subject body)
                         (preorders/mark-reminder! tx (:id e))
                         (log "reminder.enqueued" {:preorder_id (:id e)}))))))

(defn- daily!
  [db cfg]
  (let [today (format/today)
        hour (format/local-hour)
        manager (:manager-email cfg)]
    (when (>= hour (env-long "STOCK_ALERT_HOUR" 7))
      (once-a-day! db "stock-alert" today #(stock-alert! % manager)))
    (when (>= hour (env-long "SUMMARY_HOUR" 21))
      (once-a-day! db "daily-summary" today #(summary! % manager today)))))

(defn- cycle!
  [db cfg channels]
  (reminders! db)
  (when-not (= "false" (System/getenv "DAILY_JOBS"))
    (daily! db cfg))
  (let [{:keys [ok failure]} (relay! db channels)]
    (when (pos? (+ ok failure))
      (log "outbox.cycle" {:delivered ok :failures failure}))))

(defn -main
  []
  (let [cfg (config/load-config)
        db (pg/create cfg)
        ev (events/create (:kafka cfg))
        channels {"kafka" (->ChannelKafka ev)
                "email" (->ChannelEmail (email/session (:smtp-host cfg) (:smtp-port cfg)) (:email-sender cfg))}
        limit (env-long "JOBS_MAX_CYCLES" nil)
        interval (env-long "JOBS_INTERVAL_S" 5)]
    (migrations/apply! db)
    (trace/start! (System/getenv "BAKERY_OTLP_URL") "bakery-jobs")
    (log "jobs.started" {:kafka (:kafka cfg) :smtp (str (:smtp-host cfg) ":" (:smtp-port cfg))
                             :interval_s interval})
    (try
      (loop [n 1]
        (cycle! db cfg channels)
        (when (or (nil? limit) (< n limit))
          (.sleep TimeUnit/SECONDS interval)
          (recur (inc n))))
      (finally
        (try
          (trace/close!)
          (finally
            (events/close! ev)
            (pg/close! db)
            (log "jobs.finished")))))))

(-main)
