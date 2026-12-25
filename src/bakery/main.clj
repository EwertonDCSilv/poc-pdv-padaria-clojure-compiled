;; bakery.main — ponto de entrada do binário web.
(ns bakery.main
  (:require [clojure.string :as str]
            [bakery.infra.config :as config]
            [bakery.observability.log :as plog]
            [bakery.db.migrations :as migrations]
            [bakery.db.postgres :as pg]
            [bakery.infra.events :as events]
            [bakery.http.server :as server]
            [bakery.repository.users :as users]
            [bakery.http.routes :as routes]
            [bakery.observability.trace :as trace]))

(defn- ensure-admin!
  "Cria o administrador inicial (ADMIN_EMAIL/ADMIN_PASSWORD) quando não há
  nenhum usuário."
  [db cfg]
  (when (zero? (users/count-all db))
    (users/create! db {:name "Administrador" :email (str/lower-case (:admin-email cfg))
                         :password (:admin-password cfg) :role "admin"})
    (plog/emit! "bakery-web" "user.admin_created" {:notice "troque a senha padrão (ADMIN_PASSWORD)"})))

(defn -main
  "Carrega a configuração, aplica as migrações, garante o admin e serve HTTP
  até SIGINT."
  []
  (let [cfg (config/load-config)
        db (pg/create cfg)
        ev (events/create (:kafka cfg))]
    (try
      (let [new (migrations/apply! db)]
        (when (seq new)
          (plog/emit! "bakery-web" "migrations.applied" {:versions new})))
      (ensure-admin! db cfg)
      (trace/start! (System/getenv "BAKERY_OTLP_URL"))
      (server/start! (:port cfg) (routes/handler {:db db :events ev :config cfg}))
      (finally
        (try
          (trace/close!)
          (finally
            (try
              (events/close! ev)
              (finally (pg/close! db)))))))))

(-main)
