;; padaria.repository.outbox — outbox transacional (Kafka e e-mail).
;;
;; As operações do painel gravam a mensagem na mesma transação da mudança de
;; dados; o binário padaria-tarefas entrega depois (relay). Assim um Kafka ou
;; SMTP fora do ar não perde evento nem derruba a requisição. Entrega
;; at-least-once: se o processo cair entre enviar e marcar, a mensagem sai de
;; novo. Falhas recuam exponencialmente (`espera-segundos`).
(ns padaria.repository.outbox
  (:require [padaria.db.postgres :as pg]
            [padaria.observabilidade.trace :as trace]))

(defn- inserir!
  "Grava a mensagem com o traceparent W3C da requisição em curso (ou NULL),
  para o relay continuar o mesmo trace."
  [db tipo destino chave conteudo]
  (:id (pg/consultar-um db (str "INSERT INTO outbox (tipo, destino, chave, conteudo, traceparent)"
                                " VALUES (?, ?, ?, ?, ?) RETURNING id")
                        [tipo destino chave conteudo (trace/traceparent-atual)])))

(defn kafka!
  "Enfileira `valor` (JSON) para o tópico `topico` com `chave`."
  [db topico chave valor]
  (inserir! db "kafka" topico chave valor))

(defn email!
  "Enfileira um e-mail de texto para `para`."
  [db para assunto corpo]
  (inserir! db "email" para assunto corpo))

(defn espera-segundos
  "Recuo após a `tentativas`-ésima falha: 2^n segundos, no máximo 5 minutos."
  [tentativas]
  (min 300 (reduce * 1 (repeat (min tentativas 9) 2))))

(defn reservar
  "Até `limite` mensagens vencidas, travadas (FOR UPDATE SKIP LOCKED) para
  que outro relay não as pegue. Use dentro de pg/transacao."
  [db limite]
  (pg/consultar db (str "SELECT id, tipo, destino, chave, conteudo, tentativas, traceparent FROM outbox"
                        " WHERE enviado_em IS NULL AND proxima_tentativa <= now()"
                        " ORDER BY id LIMIT CAST(? AS integer) FOR UPDATE SKIP LOCKED")
                [limite]))

(defn marcar-enviada!
  [db id]
  (pg/executar! db "UPDATE outbox SET enviado_em = now(), ultimo_erro = NULL WHERE id = ?" [id]))

(defn marcar-falha!
  "Registra a falha e agenda a próxima tentativa."
  [db {:keys [id tentativas]} erro]
  (pg/executar! db (str "UPDATE outbox SET tentativas = tentativas + 1, ultimo_erro = ?,"
                        " proxima_tentativa = now() + make_interval(secs => CAST(? AS integer))"
                        " WHERE id = ?")
                [(subs (str erro) 0 (min 500 (count (str erro))))
                 (espera-segundos (inc tentativas)) id]))

(defn situacao
  "Contagem de mensagens {:pendentes :com_erro :enviadas_hoje}."
  [db]
  (pg/consultar-um db (str "SELECT COUNT(*) FILTER (WHERE enviado_em IS NULL) AS pendentes,"
                           " COUNT(*) FILTER (WHERE enviado_em IS NULL AND tentativas > 0) AS com_erro,"
                           " COUNT(*) FILTER (WHERE enviado_em >= date_trunc('day', now())) AS enviadas_hoje"
                           " FROM outbox")
                   []))
