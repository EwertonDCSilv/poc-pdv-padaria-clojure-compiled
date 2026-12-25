;; bakery.services.preorders — agenda de encomendas com retirada marcada.
;;
;; Criar e mudar status gravam, na mesma transação, o evento Kafka
;; (bakery.preorders), o e-mail ao cliente (quando há e-mail e o status
;; avisa — multimétodo model.preorder/customer-notice) e a auditoria.
(ns bakery.services.preorders
  (:require [bakery.db.postgres :as pg]
            [bakery.util.format :as format]
            [bakery.util.json :as json]
            [bakery.model.preorder :as preorder]
            [bakery.repository.audit :as audit]
            [bakery.repository.preorders :as repo]
            [bakery.repository.outbox :as outbox]))

(def topic "bakery.preorders")

(defn to-screen
  "Encomenda com textos de exibição e as ações possíveis."
  [e]
  (assoc (preorder/texts e) :actions (preorder/possible-actions (:status e))))

(defn- event
  [kind e]
  (json/write {:kind kind :preorder (:id e) :status (:status e) :pickup (:local_pickup e)
                  :value (json/decimal (:value e)) :at (format/now-iso)}))

(defn- notify!
  "Enfileira o e-mail do cliente para o `status`, se houver e-mail e aviso."
  [tx e status]
  (when-let [{:keys [subject body]} (and (:email e) (preorder/customer-notice status e))]
    (outbox/email! tx (:email e) subject body)))

(defn create!
  "Registra a encomenda `e` (validada), avisa o cliente e audita. Devolve o id."
  [db user e]
  (pg/transaction
   db
   (fn [tx]
     (let [id (repo/create! tx e (:id user))
           saves (to-screen (repo/fetch tx id))]
       (outbox/kafka! tx topic (str id) (event "PREORDER_CREATED" saves))
       (notify! tx saves "SCHEDULED")
       (audit/record! tx user "preorder.create" "preorder" id
                       (str (:customer e) " — " (:description e) " — retirada " (:pickup_text saves)))
       id))))

(defn change-status!
  "Aplica a `action` à encomenda `e` partindo do status `current` (controle
  otimista). Devolve true se mudou; false se a ação não vale ou a encomenda
  mudou no meio do caminho."
  [db user e current action]
  (let [new (preorder/transition current action)
        effect (fn [tx]
                 (let [e2 (assoc e :status new)]
                   (outbox/kafka! tx topic (str (:id e)) (event "PREORDER_STATUS" e2))
                   (notify! tx e2 new)
                   (audit/record! tx user "preorder.status" "preorder" (:id e)
                                   (str (:customer e) ": " current " -> " new))))]
    (boolean (and new (repo/change-status! db (:id e) current new effect)))))
