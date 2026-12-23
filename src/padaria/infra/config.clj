;; padaria.infra.config — configuração por variáveis de ambiente, com padrões para o
;; Postgres, o Kafka e o Mailpit do docker-compose.yml. Senhas aceitam também
;; <NOME>_FILE (Docker secrets): o arquivo tem precedência sobre a variável.
(ns padaria.infra.config
  (:require [clojure.string :as str]))

(defn- env
  [nome padrao]
  (or (System/getenv nome) padrao))

(defn- segredo
  "Conteúdo do arquivo em `nome`_FILE (sem espaços nas pontas), ou a variável
  `nome`, ou `padrao`."
  [nome padrao]
  (if-let [arquivo (System/getenv (str nome "_FILE"))]
    (str/trim (slurp arquivo))
    (env nome padrao)))

(defn carregar
  "Mapa de configuração dos binários (web, worker e simulador)."
  []
  {:porta (Long/parseLong (env "PORT" "8080"))
   :db-url (env "DB_URL" "jdbc:postgresql://127.0.0.1:5544/padaria")
   :db-user (env "DB_USER" "padaria")
   :db-password (segredo "DB_PASSWORD" "padaria")
   ;; Pool HikariCP: poucas conexões (processo single-thread) e espera curta
   ;; por conexão quando o banco está fora.
   :db-pool-max (Long/parseLong (env "DB_POOL_MAX" "3"))
   :db-pool-timeout-ms (Long/parseLong (env "DB_POOL_TIMEOUT_MS" "2000"))
   :redis-url (env "REDIS_URL" "redis://127.0.0.1:6380/0")
   :cache-prefixo (env "CACHE_PREFIXO" "padaria:v4")
   :cache-ativo (not= "false" (env "CACHE_ATIVO" "true"))
   :kafka (env "KAFKA_BOOTSTRAP" "127.0.0.1:9094")
   :kafka-grupo (env "KAFKA_GROUP" "padaria-worker")
   :admin-email (env "ADMIN_EMAIL" "admin@padaria.local")
   :admin-senha (segredo "ADMIN_SENHA" "padaria123")
   ;; true só atrás de um proxy que sobrescreve X-Real-IP (o nginx do
   ;; Compose). Sem proxy, o header seria forjável por qualquer cliente.
   :confiar-proxy (= "true" (env "PADARIA_CONFIAR_PROXY" "false"))
   ;; Recebedor das cobranças PIX do balcão (chave, nome e cidade do BR Code).
   :pix-chave (env "PIX_CHAVE" "pix@padaria.local")
   :pix-nome (env "PIX_NOME" "Padaria Randon")
   :pix-cidade (env "PIX_CIDADE" "Sao Paulo")
   ;; E-mail (padaria-tarefas): SMTP do Mailpit no docker-compose.
   :smtp-host (env "SMTP_HOST" "127.0.0.1")
   :smtp-porta (env "SMTP_PORT" "1025")
   :email-remetente (env "EMAIL_REMETENTE" "padaria@padaria.local")
   :gerente-email (env "GERENTE_EMAIL" "gerente@padaria.local")})
