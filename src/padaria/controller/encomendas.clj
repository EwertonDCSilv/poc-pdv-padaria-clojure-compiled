;; padaria.controller.encomendas — agenda de encomendas com retirada marcada.
;;
;; Criar e mudar status gravam, na mesma transação, o evento Kafka
;; (padaria.encomendas), o e-mail ao cliente (quando há e-mail e o status
;; avisa — multimétodo model.encomenda/aviso-cliente) e a auditoria.
(ns padaria.controller.encomendas
  (:require [padaria.controller.produtos :refer [id-param]]
            [padaria.db.postgres :as pg]
            [padaria.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.json :as json]
            [padaria.model.encomenda :as encomenda]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.encomendas :as repo]
            [padaria.repository.outbox :as outbox]
            [padaria.view.encomendas :as view]
            [padaria.view.produtos :as view-produtos]))

(def topico "padaria.encomendas")

(def mensagens
  {"criada" "Encomenda registrada."
   "status" "Status da encomenda atualizado."
   "conflito" "A encomenda mudou enquanto você agia; confira e tente de novo."})

(defn- para-tela
  "Encomenda com textos de exibição e as ações possíveis."
  [e]
  (assoc (encomenda/textos e) :acoes (encomenda/acoes-possiveis (:status e))))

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

(defn- evento
  [tipo e]
  (json/escrever {:tipo tipo :encomenda (:id e) :status (:status e) :retirada (:retirada_local e)
                  :valor (json/decimal (:valor e)) :em (formato/agora-iso)}))

(defn- avisar!
  "Enfileira o e-mail do cliente para o `status`, se houver e-mail e aviso."
  [tx e status]
  (when-let [{:keys [assunto corpo]} (and (:email e) (encomenda/aviso-cliente status e))]
    (outbox/email! tx (:email e) assunto corpo)))

(defn criar
  "POST /encomendas"
  [req]
  (let [r (encomenda/validar (:form req) (formato/agora-local))]
    (if-let [e (:encomenda r)]
      (let [id (pg/transacao
                (:db req)
                (fn [tx]
                  (let [id (repo/criar! tx e (:id (:usuario req)))
                        salva (para-tela (repo/buscar tx id))]
                    (outbox/kafka! tx topico (str id) (evento "ENCOMENDA_CRIADA" salva))
                    (avisar! tx salva "AGENDADA")
                    (aud/registrar! tx (:usuario req) "encomenda.criar" "encomenda" id
                                    (str (:cliente e) " — " (:descricao e) " — retirada " (:retirada_texto salva)))
                    id)))]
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
           novo (encomenda/transicao atual (get-in req [:form :acao]))
           volta (str "/encomendas/" (:id e) "?msg=")
           efeito (fn [tx]
                    (let [e2 (assoc e :status novo)]
                      (outbox/kafka! tx topico (str (:id e)) (evento "ENCOMENDA_STATUS" e2))
                      (avisar! tx e2 novo)
                      (aud/registrar! tx (:usuario req) "encomenda.status" "encomenda" (:id e)
                                      (str (:cliente e) ": " atual " -> " novo))))]
       (if (and novo (repo/mudar-status! (:db req) (:id e) atual novo efeito))
         (resp/redirecionar (str volta "status"))
         (resp/redirecionar (str volta "conflito")))))))
