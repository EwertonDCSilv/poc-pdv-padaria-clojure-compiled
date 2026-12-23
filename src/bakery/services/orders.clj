;; bakery.services.orders — status dos pedidos do iFood e simulação.
;;
;; A mudança de status grava no banco, na mesma transação, o evento para o
;; Kafka (bakery.orders.status) na outbox e a auditoria; o bakery-jobs
;; entrega o evento. Kafka fora do ar não perde a mudança.
(ns bakery.services.orders
  (:require [bakery.infra.events :as events]
            [bakery.model.order :as order]
            [bakery.repository.audit :as audit]
            [bakery.repository.stores :as stores]
            [bakery.repository.outbox :as outbox]
            [bakery.repository.orders :as repo]
            [bakery.repository.products :as products]
            [bakery.services.ifood :as ifood]))

(defn change-status!
  "Aplica a `action` ao pedido `p` partindo do status `current` (controle
  otimista); cancelar devolve o estoque. Devolve true se mudou."
  [db user p current action]
  (let [new (order/transition current action)
        effect (fn [tx]
                 (outbox/kafka! tx ifood/topic-status (:ifood_id p) (ifood/event-status (:ifood_id p) new))
                 (audit/record! tx user "order.status" "order" (:id p)
                                 (str "#" (:code p) ": " current " -> " new)))]
    (boolean (and new (repo/change-status! db (:id p) current new (:id user) effect)))))

(defn simulate!
  "Publica no tópico ifood.orders um pedido de teste com produtos que têm
  estoque na Matriz (a loja ligada ao iFood). Devolve :published,
  :no-kafka ou :no-products."
  [db ev]
  (let [catalog (filterv #(pos? (:stock %)) (products/list-all db (stores/hq-id db) ""))]
    (if (empty? catalog)
      :no-products
      (let [[key value] (ifood/key-and-json (ifood/simulated-event catalog))]
        (if (:error (events/attempt-publish! ev ifood/topic-orders key value))
          :no-kafka
          :published)))))
