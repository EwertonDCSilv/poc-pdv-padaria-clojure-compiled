;; bakery.infra.config — configuração por variáveis de ambiente, com padrões para o
;; Postgres, o Kafka e o Mailpit do docker-compose.yml. Senhas aceitam também
;; <NOME>_FILE (Docker secrets): o arquivo tem precedência sobre a variável.
(ns bakery.infra.config
  (:require [clojure.string :as str]))

(defn- env
  [name default]
  (or (System/getenv name) default))

(defn- secret
  "Conteúdo do arquivo em `name`_FILE (sem espaços nas pontas), ou a variável
  `name`, ou `default`."
  [name default]
  (if-let [file (System/getenv (str name "_FILE"))]
    (str/trim (slurp file))
    (env name default)))

(defn load-config
  "Mapa de configuração dos binários (web, worker e simulador)."
  []
  {:port (Long/parseLong (env "PORT" "8080"))
   :db-url (env "DB_URL" "jdbc:postgresql://127.0.0.1:5544/bakery")
   :db-user (env "DB_USER" "bakery")
   :db-password (secret "DB_PASSWORD" "bakery")
   ;; Pool HikariCP: poucas conexões (processo single-thread) e espera curta
   ;; por conexão quando o banco está fora.
   :db-pool-max (Long/parseLong (env "DB_POOL_MAX" "3"))
   :db-pool-timeout-ms (Long/parseLong (env "DB_POOL_TIMEOUT_MS" "2000"))
   :redis-url (env "REDIS_URL" "redis://127.0.0.1:6380/0")
   :cache-prefix (env "CACHE_PREFIX" "bakery:v4")
   :cache-enabled (not= "false" (env "CACHE_ENABLED" "true"))
   :kafka (env "KAFKA_BOOTSTRAP" "127.0.0.1:9094")
   :kafka-group (env "KAFKA_GROUP" "bakery-worker")
   :admin-email (env "ADMIN_EMAIL" "admin@bakery.local")
   :admin-password (secret "ADMIN_PASSWORD" "padaria123")
   ;; true só atrás de um proxy que sobrescreve X-Real-IP (o nginx do
   ;; Compose). Sem proxy, o header seria forjável por qualquer cliente.
   :trust-proxy (= "true" (env "BAKERY_TRUST_PROXY" "false"))
   ;; Recebedor das cobranças PIX do balcão (chave, nome e cidade do BR Code).
   :pix-key (env "PIX_KEY" "pix@bakery.local")
   :pix-name (env "PIX_NAME" "Padaria Randon")
   :pix-city (env "PIX_CITY" "Sao Paulo")
   ;; E-mail (bakery-jobs): SMTP do Mailpit no docker-compose.
   :smtp-host (env "SMTP_HOST" "127.0.0.1")
   :smtp-port (env "SMTP_PORT" "1025")
   :email-sender (env "EMAIL_SENDER" "bakery@bakery.local")
   :manager-email (env "MANAGER_EMAIL" "manager@bakery.local")})
