;; bakery.repository.outbox — outbox transacional (Kafka e e-mail).
;;
;; As operações do painel gravam a mensagem na mesma transação da mudança de
;; dados; o binário bakery-jobs entrega depois (relay). Assim um Kafka ou
;; SMTP fora do ar não perde evento nem derruba a requisição. Entrega
;; at-least-once: se o processo cair entre enviar e marcar, a mensagem sai de
;; novo. Falhas recuam exponencialmente (`wait-seconds`).
(ns bakery.repository.outbox
  (:require [bakery.db.postgres :as pg]
            [bakery.observability.trace :as trace]))

(defn- insert!
  "Grava a mensagem com o traceparent W3C da requisição em curso (ou NULL),
  para o relay continuar o mesmo trace."
  [db kind destination key content]
  (:id (pg/query-one db (str "INSERT INTO outbox (kind, destination, key, content, traceparent)"
                                " VALUES (?, ?, ?, ?, ?) RETURNING id")
                        [kind destination key content (trace/current-traceparent)])))

(defn kafka!
  "Enfileira `value` (JSON) para o tópico `topic` com `key`."
  [db topic key value]
  (insert! db "kafka" topic key value))

(defn email!
  "Enfileira um e-mail de texto para `to`."
  [db to subject body]
  (insert! db "email" to subject body))

(defn wait-seconds
  "Recuo após a `attempts`-ésima falha: 2^n segundos, no máximo 5 minutos."
  [attempts]
  (min 300 (reduce * 1 (repeat (min attempts 9) 2))))

(defn reserve
  "Até `limit` mensagens vencidas, travadas (FOR UPDATE SKIP LOCKED) para
  que outro relay não as pegue. Use dentro de pg/transaction."
  [db limit]
  (pg/query db (str "SELECT id, kind, destination, key, content, attempts, traceparent FROM outbox"
                        " WHERE sent_at IS NULL AND next_attempt <= now()"
                        " ORDER BY id LIMIT CAST(? AS integer) FOR UPDATE SKIP LOCKED")
                [limit]))

(defn mark-sent!
  [db id]
  (pg/run! db "UPDATE outbox SET sent_at = now(), last_error = NULL WHERE id = ?" [id]))

(defn mark-failure!
  "Registra a falha e agenda a próxima tentativa."
  [db {:keys [id attempts]} error]
  (pg/run! db (str "UPDATE outbox SET attempts = attempts + 1, last_error = ?,"
                        " next_attempt = now() + make_interval(secs => CAST(? AS integer))"
                        " WHERE id = ?")
                [(subs (str error) 0 (min 500 (count (str error))))
                 (wait-seconds (inc attempts)) id]))

(defn status
  "Contagem de mensagens {:pending :with_error :sent_today}."
  [db]
  (pg/query-one db (str "SELECT COUNT(*) FILTER (WHERE sent_at IS NULL) AS pending,"
                           " COUNT(*) FILTER (WHERE sent_at IS NULL AND attempts > 0) AS with_error,"
                           " COUNT(*) FILTER (WHERE sent_at >= date_trunc('day', now())) AS sent_today"
                           " FROM outbox")
                   []))
