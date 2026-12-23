;; padaria.controller.encomendas — agenda de encomendas com retirada marcada
;; (HTTP). Gravação, evento, aviso ao cliente e auditoria ficam em
;; padaria.services.encomendas.
(ns padaria.controller.encomendas
  (:require [padaria.controller.produtos :refer [id-param]]
            [padaria.util.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.model.encomenda :as encomenda]
            [padaria.repository.encomendas :as repo]
            [padaria.services.encomendas :as servico]
            [padaria.view.encomendas :as view]
            [padaria.view.produtos :as view-produtos]))

(def mensagens
  {"criada" "Encomenda registrada."
   "status" "Status da encomenda atualizado."
   "conflito" "A encomenda mudou enquanto você agia; confira e tente de novo."})

(def ^:private para-tela servico/para-tela)

(defn- com-mensagem
  [dados req]
  (let [m (get-in req [:query :msg])]
    (assoc dados :msg m :mensagem (get mensagens m) :alerta (= m "conflito"))))

(defn index
  "GET /encomendas?status= — agenda das abertas, ou lista por status."
  [req]
  (let [db (:db req)
        status (get-in req [:query :status] "")
        status (if (some #(= status %) encomenda/status-validos) status "")
        hoje (formato/hoje)
        abertas (mapv para-tela (repo/abertas db))
        dados (com-mensagem {:status status :status_validos encomenda/status-validos
                             :contagem (repo/contagem-por-status db) :hoje hoje
                             :atrasadas (filterv #(neg? (compare (:retirada_local %) (formato/agora-local))) abertas)
                             :agenda (encomenda/agenda abertas #(formato/rotulo-dia hoje %))
                             :lista (when (seq status) (mapv para-tela (repo/por-status db status)))}
                            req)]
    (resp/pagina req 200 "encomendas" dados #(view/agenda (:usuario req) dados))))

(defn- formulario
  [req status dados]
  (resp/pagina req status "encomenda-form" dados #(view/formulario (:usuario req) dados)))

(defn nova
  "GET /encomendas/nova"
  [req]
  (formulario req 200 {:campos {:data (formato/somar-dias (formato/hoje) 1) :hora "10:00" :sinal ""} :erros {}}))

(defn criar
  "POST /encomendas"
  [req]
  (let [r (encomenda/validar (:form req) (formato/agora-local))]
    (if-let [e (:encomenda r)]
      (let [id (servico/criar! (:db req) (:usuario req) e)]
        (resp/redirecionar (str "/encomendas/" id "?msg=criada")))
      (formulario req 422 r))))

(defn- com-encomenda
  [req f]
  (if-let [e (some->> (id-param req) (repo/buscar (:db req)))]
    (f (para-tela e))
    (resp/pagina req 404 "nao-encontrado" {} #(view-produtos/nao-encontrado (:usuario req)))))

(defn mostrar
  "GET /encomendas/:id"
  [req]
  (com-encomenda req (fn [e]
                       (let [dados (com-mensagem {:encomenda e} req)]
                         (resp/pagina req 200 "encomenda" dados #(view/detalhe (:usuario req) dados))))))

(defn mudar-status
  "POST /encomendas/:id/status (acao, de)"
  [req]
  (com-encomenda
   req
   (fn [e]
     (let [atual (get-in req [:form :de] (:status e))
           volta (str "/encomendas/" (:id e) "?msg=")]
       (if (servico/mudar-status! (:db req) (:usuario req) e atual (get-in req [:form :acao]))
         (resp/redirecionar (str volta "status"))
         (resp/redirecionar (str volta "conflito")))))))
