;; padaria.config — configuração por variáveis de ambiente, com padrões para o
;; Postgres, o Kafka e o Mailpit do docker-compose.yml.
(ns padaria.config)

(defn- env
  [nome padrao]
  (or (System/getenv nome) padrao))

(defn carregar
  "Mapa de configuração dos binários (web, worker e simulador)."
  []
  {:porta (Long/parseLong (env "PORT" "8080"))
   :db-url (env "DB_URL" "jdbc:postgresql://127.0.0.1:5544/padaria")
   :db-user (env "DB_USER" "padaria")
   :db-password (env "DB_PASSWORD" "padaria")
   :redis-url (env "REDIS_URL" "redis://127.0.0.1:6380/0")
   :cache-prefixo (env "CACHE_PREFIXO" "padaria:v4")
   :cache-ativo (not= "false" (env "CACHE_ATIVO" "true"))
   :kafka (env "KAFKA_BOOTSTRAP" "127.0.0.1:9094")
   :kafka-grupo (env "KAFKA_GROUP" "padaria-worker")
   :admin-email (env "ADMIN_EMAIL" "admin@padaria.local")
   :admin-senha (env "ADMIN_SENHA" "padaria123")
   ;; Recebedor das cobranças PIX do balcão (chave, nome e cidade do BR Code).
   :pix-chave (env "PIX_CHAVE" "pix@padaria.local")
   :pix-nome (env "PIX_NOME" "Padaria Randon")
   :pix-cidade (env "PIX_CIDADE" "Sao Paulo")
   ;; E-mail (padaria-tarefas): SMTP do Mailpit no docker-compose.
   :smtp-host (env "SMTP_HOST" "127.0.0.1")
   :smtp-porta (env "SMTP_PORT" "1025")
   :email-remetente (env "EMAIL_REMETENTE" "padaria@padaria.local")
   :gerente-email (env "GERENTE_EMAIL" "gerente@padaria.local")})
