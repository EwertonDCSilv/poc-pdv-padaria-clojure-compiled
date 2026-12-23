;; padaria.tarefas — binário de tarefas em segundo plano (padaria-tarefas).
;;
;; A cada ciclo (TAREFAS_INTERVALO_S, padrão 5 s):
;; 1. lembretes: e-mail da véspera para encomendas com retirada nas próximas
;;    24 h (uma vez por encomenda);
;; 2. tarefas diárias, uma vez por dia (tabela tarefas_execucoes): alerta de
;;    estoque abaixo do mínimo (a partir de ALERTA_ESTOQUE_HORA, padrão 7) e
;;    resumo do dia para o gerente (a partir de RESUMO_HORA, padrão 21);
;; 3. relay da outbox: entrega mensagens pendentes ao Kafka e ao SMTP, com
;;    recuo exponencial nas falhas.
;; Os canais de entrega implementam o protocolo Canal (defrecord por canal).
;; A ponte JVM não aceita callbacks nem threads, então o agendamento é este
;; laço com TimeUnit.sleep. TAREFAS_MAX_CICLOS=n encerra após n ciclos e
;; TAREFAS_DIARIAS=nao desliga as tarefas diárias (testes).
(ns padaria.tarefas
  (:require [clojure.string :as str]
            [padaria.infra.config :as config]
            [padaria.db.migracoes :as migracoes]
            [padaria.db.postgres :as pg]
            [padaria.infra.email :as email]
            [padaria.infra.eventos :as eventos]
            [padaria.util.formato :as formato]
            [padaria.observabilidade.log :as plog]
            [padaria.model.encomenda :as encomenda]
            [padaria.services.relatorios :as relatorios]
            [padaria.repository.encomendas :as encomendas]
            [padaria.repository.estoque :as estoque]
            [padaria.repository.outbox :as outbox]
            [padaria.observabilidade.trace :as trace])
  (:import (java.util.concurrent TimeUnit)))

(defn- log
  ([evento] (log evento {}))
  ([evento campos] (plog/emitir! "padaria-tarefas" evento campos)))

(defn- env-long
  [nome padrao]
  (if-let [s (System/getenv nome)] (Long/parseLong s) padrao))

;; ------------------------------------------------------------ canais

(defprotocol Canal
  (entregar! [canal mensagem] "Entrega uma mensagem da outbox; lança em falha."))

(defrecord CanalKafka [eventos]
  Canal
  (entregar! [_ m]
    (eventos/publicar! eventos (:destino m) (:chave m) (:conteudo m)
                       {"traceparent" (:traceparent-saida m)})))

(defrecord CanalEmail [sessao remetente]
  Canal
  (entregar! [_ m]
    (email/enviar! sessao remetente {:para (:destino m) :assunto (:chave m) :corpo (:conteudo m)})))

(defn- erro-texto
  [e]
  (or (ex-message e) (.getMessage e) (str e)))

(defn- tentar!
  "Entrega `m` pelo canal do seu tipo e marca o resultado. Devolve :ok ou :falha.
  A entrega continua o trace da requisição que gravou a mensagem."
  [tx canais m]
  (trace/relay
   (:traceparent m) (:tipo m) (:destino m)
   (fn [trace-id saida]
     (let [campos (cond-> {:canal (:tipo m) :mensagem_id (:id m)} trace-id (assoc :trace_id trace-id))]
       (try
         (entregar! (get canais (:tipo m)) (assoc m :traceparent-saida saida))
         (outbox/marcar-enviada! tx (:id m))
         (log "outbox.entregue" campos)
         :ok
         (catch Exception e
           (log "outbox.falha" (assoc campos :tentativas (inc (:tentativas m)) :erro (erro-texto e)))
           (outbox/marcar-falha! tx m (erro-texto e))
           :falha))))))

(defn relay!
  "Entrega até 20 mensagens vencidas da outbox. Devolve {:ok n :falha n}."
  [db canais]
  (pg/transacao db (fn [tx]
                     (reduce (fn [acc m] (update acc (tentar! tx canais m) inc))
                             {:ok 0 :falha 0}
                             (outbox/reservar tx 20)))))

;; ------------------------------------------------------------ agenda

(defn- uma-vez-por-dia!
  "Executa (f tx) se a `tarefa` ainda não rodou no `dia`, na mesma transação
  que registra a execução."
  [db tarefa dia f]
  (pg/transacao db (fn [tx]
                     (when (= 1 (pg/executar! tx (str "INSERT INTO tarefas_execucoes (tarefa, dia)"
                                                      " VALUES (?, CAST(? AS date)) ON CONFLICT DO NOTHING")
                                              [tarefa dia]))
                       (f tx)
                       (log "tarefa.diaria" {:tarefa tarefa :dia dia})))))

(defn- alerta-estoque!
  [tx gerente]
  (let [baixos (estoque/abaixo-do-minimo tx nil)]
    (when (seq baixos)
      (outbox/email! tx gerente (str "Estoque baixo: " (count baixos) " produto(s)")
                     (str "Produtos abaixo do estoque mínimo:\n\n"
                          (str/join "\n" (map #(str "- " (:loja %) " · " (:nome %) ": " (:estoque %) " (mínimo " (:estoque_minimo %) ")")
                                              baixos)))))))

(defn- resumo!
  [tx gerente dia]
  (let [{:keys [assunto corpo]} (relatorios/resumo-do-dia tx dia)]
    (outbox/email! tx gerente assunto corpo)))

(defn- lembretes!
  "Enfileira o lembrete da véspera de cada encomenda que ainda não recebeu."
  [db]
  (doseq [e (encomendas/para-lembrar db)]
    (pg/transacao db (fn [tx]
                       (let [{:keys [assunto corpo]} (encomenda/lembrete (encomenda/textos e))]
                         (outbox/email! tx (:email e) assunto corpo)
                         (encomendas/marcar-lembrete! tx (:id e))
                         (log "lembrete.enfileirado" {:encomenda_id (:id e)}))))))

(defn- diarias!
  [db cfg]
  (let [hoje (formato/hoje)
        hora (formato/hora-local)
        gerente (:gerente-email cfg)]
    (when (>= hora (env-long "ALERTA_ESTOQUE_HORA" 7))
      (uma-vez-por-dia! db "alerta-estoque" hoje #(alerta-estoque! % gerente)))
    (when (>= hora (env-long "RESUMO_HORA" 21))
      (uma-vez-por-dia! db "resumo-diario" hoje #(resumo! % gerente hoje)))))

(defn- ciclo!
  [db cfg canais]
  (lembretes! db)
  (when-not (= "nao" (System/getenv "TAREFAS_DIARIAS"))
    (diarias! db cfg))
  (let [{:keys [ok falha]} (relay! db canais)]
    (when (pos? (+ ok falha))
      (log "outbox.ciclo" {:entregues ok :falhas falha}))))

(defn -main
  []
  (let [cfg (config/carregar)
        db (pg/criar cfg)
        ev (eventos/criar (:kafka cfg))
        canais {"kafka" (->CanalKafka ev)
                "email" (->CanalEmail (email/sessao (:smtp-host cfg) (:smtp-porta cfg)) (:email-remetente cfg))}
        limite (env-long "TAREFAS_MAX_CICLOS" nil)
        intervalo (env-long "TAREFAS_INTERVALO_S" 5)]
    (migracoes/aplicar! db)
    (trace/iniciar! (System/getenv "PADARIA_OTLP_URL") "padaria-tarefas")
    (log "tarefas.iniciado" {:kafka (:kafka cfg) :smtp (str (:smtp-host cfg) ":" (:smtp-porta cfg))
                             :intervalo_s intervalo})
    (try
      (loop [n 1]
        (ciclo! db cfg canais)
        (when (or (nil? limite) (< n limite))
          (.sleep TimeUnit/SECONDS intervalo)
          (recur (inc n))))
      (finally
        (try
          (trace/fechar!)
          (finally
            (eventos/fechar! ev)
            (pg/fechar! db)
            (log "tarefas.encerrado")))))))

(-main)
