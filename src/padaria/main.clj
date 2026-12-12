;; padaria.main — ponto de entrada do binário web.
(ns padaria.main
  (:require [clojure.string :as str]
            [padaria.config :as config]
            [padaria.db.migracoes :as migracoes]
            [padaria.db.postgres :as pg]
            [padaria.eventos :as eventos]
            [padaria.http.server :as server]
            [padaria.repository.usuarios :as usuarios]
            [padaria.routes :as routes]
            [padaria.trace :as trace]))

(defn- garantir-admin!
  "Cria o administrador inicial (ADMIN_EMAIL/ADMIN_SENHA) quando não há
  nenhum usuário."
  [db cfg]
  (when (zero? (usuarios/contar db))
    (usuarios/criar! db {:nome "Administrador" :email (str/lower-case (:admin-email cfg))
                         :senha (:admin-senha cfg) :papel "admin"})
    (println "usuário inicial criado:" (:admin-email cfg) "(troque a senha padrão)")
    (flush)))

(defn -main
  "Carrega a configuração, aplica as migrações, garante o admin e serve HTTP
  até SIGINT."
  []
  (let [cfg (config/carregar)
        db (pg/criar cfg)
        ev (eventos/criar (:kafka cfg))]
    (try
      (let [novas (migracoes/aplicar! db)]
        (when (seq novas)
          (println "migrações aplicadas:" (str/join ", " novas))
          (flush)))
      (garantir-admin! db cfg)
      (trace/iniciar! (System/getenv "PADARIA_OTLP_URL"))
      (server/iniciar! (:porta cfg) (routes/handler {:db db :eventos ev :config cfg}))
      (finally
        (try
          (trace/fechar!)
          (finally
            (try
              (eventos/fechar! ev)
              (finally (pg/fechar! db)))))))))

(-main)
