;; padaria.controller.pedidos — painel dos pedidos do iFood (HTTP). A mudança
;; de status e a simulação ficam em padaria.services.pedidos.
(ns padaria.controller.pedidos
  (:require [padaria.controller.produtos :refer [id-param]]
            [padaria.util.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.model.pedido :as pedido]
            [padaria.repository.pedidos :as repo]
            [padaria.services.pedidos :as servico]
            [padaria.view.pedidos :as view]
            [padaria.view.produtos :as view-produtos]))

(defn- para-tela [p]
  (assoc p :recebido_em_texto (formato/data-hora (:recebido_em p))
           :acoes (pedido/acoes-possiveis (:status p))))

(defn index
  "GET /pedidos?status="
  [req]
  (let [status (get-in req [:query :status] "")
        status (if (some #(= status %) pedido/status-validos) status "")
        dados {:pedidos (mapv para-tela (repo/listar (:db req) status))
               :status status :status_validos pedido/status-validos
               :contagem (repo/contagem-por-status (:db req))
               :msg (get-in req [:query :msg])}]
    (resp/pagina req 200 "pedidos" (assoc dados :mensagem (get view/mensagens (:msg dados))) #(view/lista (assoc dados :usuario (:usuario req))))))

(defn- com-pedido
  [req f]
  (if-let [p (some->> (id-param req) (repo/buscar (:db req)))]
    (f p)
    (resp/pagina req 404 "nao-encontrado" {} #(view-produtos/nao-encontrado (:usuario req)))))

(defn mostrar
  "GET /pedidos/:id"
  [req]
  (com-pedido req (fn [p]
                   (let [dados {:pedido (para-tela p) :msg (get-in req [:query :msg])}]
                     (resp/pagina req 200 "pedido" (assoc dados :mensagem (get view/mensagens (:msg dados))) #(view/detalhe (assoc dados :usuario (:usuario req))))))))

(defn mudar-status
  "POST /pedidos/:id/status (acao=confirmar|despachar|entregar|cancelar)."
  [req]
  (com-pedido
   req
   (fn [p]
     (let [atual (get-in req [:form :de] (:status p))
           volta (str "/pedidos/" (:id p) "?msg=")]
       (if (servico/mudar-status! (:db req) (:usuario req) p atual (get-in req [:form :acao]))
         (resp/redirecionar (str volta "status"))
         (resp/redirecionar (str volta "conflito")))))))

(defn simular
  "POST /pedidos/simular — publica um pedido de teste no tópico ifood.pedidos."
  [req]
  (case (servico/simular! (:db req) (:eventos req))
    :sem-produtos (resp/redirecionar "/pedidos")
    :sem-kafka (resp/redirecionar "/pedidos?msg=sem-kafka")
    (resp/redirecionar "/pedidos?msg=simulado")))
