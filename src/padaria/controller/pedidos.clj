;; padaria.controller.pedidos — painel dos pedidos do iFood.
;;
;; A mudança de status grava no banco e depois publica o evento no Kafka
;; (padaria.pedidos.status). Se o Kafka estiver fora, o status fica gravado e a
;; tela avisa; não há outbox transacional (ver LIMITACOES.md).
(ns padaria.controller.pedidos
  (:require [padaria.controller.produtos :refer [id-param]]
            [padaria.eventos :as eventos]
            [padaria.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.ifood :as ifood]
            [padaria.model.pedido :as pedido]
            [padaria.repository.pedidos :as repo]
            [padaria.repository.produtos :as produtos]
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

(defn- publicar-status
  "Publica o novo status; devolve a mensagem de retorno da tela."
  [req p novo]
  (let [r (eventos/tentar-publicar! (:eventos req) ifood/topico-status (:ifood_id p)
                                    (ifood/evento-status (:ifood_id p) novo))]
    (if (:erro r) "status-sem-kafka" "status")))

(defn mudar-status
  "POST /pedidos/:id/status (acao=confirmar|despachar|entregar|cancelar)."
  [req]
  (com-pedido
   req
   (fn [p]
     (let [atual (get-in req [:form :de] (:status p))
           novo (pedido/transicao atual (get-in req [:form :acao]))
           volta (str "/pedidos/" (:id p) "?msg=")]
       (cond
         (nil? novo) (resp/redirecionar (str volta "conflito"))
         (repo/mudar-status! (:db req) (:id p) atual novo) (resp/redirecionar (str volta (publicar-status req p novo)))
         :else (resp/redirecionar (str volta "conflito")))))))

(defn simular
  "POST /pedidos/simular — publica um pedido de teste no tópico ifood.pedidos."
  [req]
  (let [catalogo (filterv #(pos? (:estoque %)) (produtos/listar (:db req) ""))]
    (if (empty? catalogo)
      (resp/redirecionar "/pedidos")
      (let [[chave valor] (ifood/chave-e-json (ifood/evento-simulado catalogo))
            r (eventos/tentar-publicar! (:eventos req) ifood/topico-pedidos chave valor)]
        (resp/redirecionar (if (:erro r) "/pedidos?msg=sem-kafka" "/pedidos?msg=simulado"))))))
