;; padaria.main — ponto de entrada do binário web.
(ns padaria.main
  (:require [clojure.string :as str]
            [padaria.infra.config :as config]
            [padaria.observabilidade.log :as plog]
            [padaria.db.migracoes :as migracoes]
            [padaria.db.postgres :as pg]
            [padaria.infra.eventos :as eventos]
            [padaria.http.server :as server]
            [padaria.repository.usuarios :as usuarios]
            [padaria.http.routes :as routes]
            [padaria.observabilidade.trace :as trace]))

(defn- garantir-admin!
  "Cria o administrador inicial (ADMIN_EMAIL/ADMIN_SENHA) quando não há
  nenhum usuário."
  [db cfg]
  (when (zero? (usuarios/contar db))
    (usuarios/criar! db {:nome "Administrador" :email (str/lower-case (:admin-email cfg))
                         :senha (:admin-senha cfg) :papel "admin"})
    (plog/emitir! "padaria-web" "usuario.admin_criado" {:aviso "troque a senha padrão (ADMIN_SENHA)"})))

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
          (plog/emitir! "padaria-web" "migracoes.aplicadas" {:versoes novas})))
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
