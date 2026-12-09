;; padaria.config — configuração por variáveis de ambiente, com padrões para o
;; Postgres e o Kafka do docker-compose.yml.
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
   :kafka (env "KAFKA_BOOTSTRAP" "127.0.0.1:9094")
   :admin-email (env "ADMIN_EMAIL" "admin@padaria.local")
   :admin-senha (env "ADMIN_SENHA" "padaria123")})
