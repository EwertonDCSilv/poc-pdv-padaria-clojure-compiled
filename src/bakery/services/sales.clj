;; bakery.services.sales — venda de balcão, confirmação de PIX e
;; cancelamento.
;;
;; Cada operação grava a venda (com a baixa ou o estorno no livro de estoque
;; da loja do caixa), o evento Kafka pela outbox e a auditoria numa única
;; transação; o bakery-jobs entrega os eventos depois. Venda PAGA só é
;; cancelada por admin; PIX pendente, por quem estiver no caixa.
(ns bakery.services.sales
  (:require [bakery.db.postgres :as pg]
            [bakery.util.money :as d]
            [bakery.util.format :as format]
            [bakery.util.json :as json]
            [bakery.model.user :as user]
            [bakery.model.sale :as sale]
            [bakery.util.pix :as pix]
            [bakery.repository.audit :as audit]
            [bakery.repository.register :as registers]
            [bakery.repository.outbox :as outbox]
            [bakery.repository.products :as products]
            [bakery.repository.promotions :as promotions]
            [bakery.repository.sales :as repo]))

(def topic "bakery.sales")

(defn now
  "Dia e hora locais, que decidem as promoções vigentes."
  []
  {:day (format/today) :hour (format/local-hour)})

(defn event
  "JSON do evento de venda para o tópico bakery.sales. O CPF não sai no
  evento; só a indicação de que houve CPF na nota."
  [kind id v]
  (json/write {:kind kind :sale id :store_id (:store_id v) :status (:status v) :method (:method v)
                  :total (json/decimal (:total v))
                  :promotion_discount (json/decimal (or (:promotion_discount v) d/zero))
                  :receipt_cpf (boolean (:cpf v)) :at (format/now-iso)
                  :items (mapv (fn [i] {:product_id (:product_id i) :name (:name i) :quantity (:quantity i)
                                        :unit_price (json/decimal (:unit_price i))
                                        :discount (json/decimal (or (:discount i) d/zero))
                                        :promotion (:promotion i)})
                               (:items v))}))

(defn- record!
  "Grava a venda montada, o evento e a auditoria na transação `tx`."
  [tx user register v]
  (let [id (repo/record! tx register (:id user) v #(pix/txid "PDV" %))
        v (assoc v :store_id (:store_id register))]
    (outbox/kafka! tx topic (str id) (event "SALE_RECORDED" id v))
    (audit/record! tx user "sale.record" "sale" id
                    (str (get sale/method-names (:method v)) " " (:total v) " (" (:status v) ")"))
    id))

(defn sell!
  "Monta e grava a venda do formulário `form` (q_<id>, desconto, forma,
  recebido, cpf) no caixa aberto do terminal `terminal-id`, com o catálogo e
  o estoque da loja do caixa e as promoções vigentes. Devolve {:id id},
  {:errors e} (venda inválida ou sem estoque, nada gravado) ou :no-register."
  [db user terminal-id form]
  (try
    (pg/transaction
     db
     (fn [tx]
       (if-let [c (registers/opened tx terminal-id)]
         (let [ids (keys (sale/quantities form))
               catalog (into {} (map (juxt :id identity) (products/fetch-ids tx (:store_id c) ids)))
               r (sale/build form catalog (assoc (now) :promotions (promotions/active tx)))]
           (if-let [v (:sale r)]
             {:id (record! tx user c v)}
             {:errors (:errors r)}))
         :no-register)))
    (catch Exception e
      ;; Só trata depois do rollback: uma baixa recusada não pode deixar
      ;; venda, itens ou movimentos parciais na transação.
      (if (= :insufficient-stock (:kind (ex-data e)))
        {:errors {:items (str (ex-message e) " (restam " (:balance (ex-data e)) ").")}}
        (throw e)))))

(defn can-cancel?
  "PIX pendente: qualquer pessoa no caixa. Venda paga: só admin."
  [u v]
  (case (:status v)
    "PENDING" true
    "PAID" (user/admin? u)
    false))

(defn confirm-pix!
  "PENDENTE -> PAGA com o caixa da venda aberto. Devolve true se confirmou."
  [db user v]
  (boolean
   (pg/transaction db
                 (fn [tx]
                   (when (and (registers/hold-open! tx (:register_id v))
                              (repo/confirm-pix! tx (:id v)))
                     (outbox/kafka! tx topic (str (:id v)) (event "SALE_PAID" (:id v) (assoc v :status "PAID")))
                     (audit/record! tx user "sale.pix" "sale" (:id v) (str "PIX " (:total v)))
                     true)))))

(defn cancel!
  "Cancela a venda `v`, devolvendo o estoque à loja de onde saiu. Devolve
  :cancelled, :forbidden (sem permissão) ou :conflict (já cancelada ou mudou
  de status no meio do caminho)."
  [db user v reason]
  (cond
    (= "CANCELLED" (:status v)) :conflict
    (not (can-cancel? user v)) :forbidden
    :else
    (if (pg/transaction db
                      (fn [tx]
                        (registers/hold-open! tx (:register_id v))
                        (when (repo/cancel! tx (:id v) (:id user) reason (:status v))
                          (outbox/kafka! tx topic (str (:id v))
                                         (event "SALE_CANCELLED" (:id v) (assoc v :status "CANCELLED")))
                          (audit/record! tx user "sale.cancel" "sale" (:id v) (str (:total v) " — " reason))
                          true)))
      :cancelled
      :conflict)))
