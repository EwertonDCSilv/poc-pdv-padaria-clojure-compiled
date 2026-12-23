;; padaria.services.encomendas — agenda de encomendas com retirada marcada.
;;
;; Criar e mudar status gravam, na mesma transação, o evento Kafka
;; (padaria.encomendas), o e-mail ao cliente (quando há e-mail e o status
;; avisa — multimétodo model.encomenda/aviso-cliente) e a auditoria.
(ns padaria.services.encomendas
  (:require [padaria.db.postgres :as pg]
            [padaria.util.formato :as formato]
            [padaria.util.json :as json]
            [padaria.model.encomenda :as encomenda]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.encomendas :as repo]
            [padaria.repository.outbox :as outbox]))

(def topico "padaria.encomendas")

(defn para-tela
  "Encomenda com textos de exibição e as ações possíveis."
  [e]
  (assoc (encomenda/textos e) :acoes (encomenda/acoes-possiveis (:status e))))

(defn- evento
  [tipo e]
  (json/escrever {:tipo tipo :encomenda (:id e) :status (:status e) :retirada (:retirada_local e)
                  :valor (json/decimal (:valor e)) :em (formato/agora-iso)}))

(defn- avisar!
  "Enfileira o e-mail do cliente para o `status`, se houver e-mail e aviso."
  [tx e status]
  (when-let [{:keys [assunto corpo]} (and (:email e) (encomenda/aviso-cliente status e))]
    (outbox/email! tx (:email e) assunto corpo)))

(defn criar!
  "Registra a encomenda `e` (validada), avisa o cliente e audita. Devolve o id."
  [db usuario e]
  (pg/transacao
   db
   (fn [tx]
     (let [id (repo/criar! tx e (:id usuario))
           salva (para-tela (repo/buscar tx id))]
       (outbox/kafka! tx topico (str id) (evento "ENCOMENDA_CRIADA" salva))
       (avisar! tx salva "AGENDADA")
       (aud/registrar! tx usuario "encomenda.criar" "encomenda" id
                       (str (:cliente e) " — " (:descricao e) " — retirada " (:retirada_texto salva)))
       id))))

(defn mudar-status!
  "Aplica a `acao` à encomenda `e` partindo do status `atual` (controle
  otimista). Devolve true se mudou; false se a ação não vale ou a encomenda
  mudou no meio do caminho."
  [db usuario e atual acao]
  (let [novo (encomenda/transicao atual acao)
        efeito (fn [tx]
                 (let [e2 (assoc e :status novo)]
                   (outbox/kafka! tx topico (str (:id e)) (evento "ENCOMENDA_STATUS" e2))
                   (avisar! tx e2 novo)
                   (aud/registrar! tx usuario "encomenda.status" "encomenda" (:id e)
                                   (str (:cliente e) ": " atual " -> " novo))))]
    (boolean (and novo (repo/mudar-status! db (:id e) atual novo efeito)))))
