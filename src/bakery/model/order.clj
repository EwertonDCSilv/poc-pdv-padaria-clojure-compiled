;; bakery.model.order — pedidos do iFood: validação do evento, totais com
;; BigDecimal (via JVM) e máquina de estados do status.
;;
;; O evento chega como dados Clojure (já convertidos de JSON por bakery.util.json):
;; {:eventId :eventType "PLACED" :createdAt
;;  :order {:id :displayId :customer {:name} :delivery {:address}
;;          :items [{:externalCode :name :quantity :unitPrice}]
;;          :total {:subTotal :deliveryFee :orderAmount}}}
;; Valores monetários são strings decimais exatas ("4.50") ou inteiros.
(ns bakery.model.order
  (:require [clojure.string :as str])
  (:import (java.math BigDecimal RoundingMode)))

(def valid-statuses ["RECEIVED" "CONFIRMED" "DISPATCHED" "DELIVERED" "CANCELLED"])

(def ^:private transitions
  "Ação -> {:from status-aceitos :to novo-status}."
  {"confirm" {:from #{"RECEIVED"} :to "CONFIRMED"}
   "dispatch" {:from #{"CONFIRMED"} :to "DISPATCHED"}
   "deliver" {:from #{"DISPATCHED"} :to "DELIVERED"}
   "cancel" {:from #{"RECEIVED" "CONFIRMED"} :to "CANCELLED"}})

(defn transition
  "Novo status ao aplicar `action` a um pedido em `status`, ou nil se proibido."
  [status action]
  (let [t (get transitions action)]
    (when (and t (contains? (:from t) status))
      (:to t))))

(defn possible-actions
  "Ações aplicáveis a um pedido em `status`, na ordem de exibição."
  [status]
  (filterv #(transition status %) ["confirm" "dispatch" "deliver" "cancel"]))

;; ------------------------------------------------------------- dinheiro

(defn- decimal
  "BigDecimal (handle Java) de uma string decimal ou inteiro, escala 2."
  [v]
  (.setScale (BigDecimal. (str v)) 2 RoundingMode/HALF_UP))

(defn- text-decimal [bd] (.toPlainString bd))

(defn- monetary-value? [v]
  (and (some? v) (re-matches #"\d{1,8}(\.\d{1,2})?" (str v))))

;; ------------------------------------------------------------- validação

(defn- item-error
  [i {:keys [name quantity unitPrice]}]
  (cond
    (str/blank? (str name)) (str "item " i ": nome ausente")
    (not (and (integer? quantity) (pos? quantity))) (str "item " i ": quantidade inválida")
    (not (monetary-value? unitPrice)) (str "item " i ": preço inválido")
    :else nil))

(defn- order-errors
  [event]
  (let [o (:order event)
        items (:items o)]
    (vec (remove nil?
                 (concat
                  [(when-not (= "PLACED" (:eventType event)) "eventType deve ser PLACED")
                   (when (str/blank? (str (:id o))) "order.id ausente")
                   (when (str/blank? (str (get-in o [:customer :name]))) "cliente ausente")
                   (when (str/blank? (str (get-in o [:delivery :address]))) "endereço ausente")
                   (when-not (re-matches #"\d{4}-\d{2}-\d{2}T.+" (str (:createdAt event))) "createdAt inválido")
                   (when-not (monetary-value? (get-in o [:total :deliveryFee])) "taxa de entrega inválida")
                   (when (or (not (vector? items)) (empty? items)) "pedido sem itens")]
                  (when (vector? items) (map-indexed item-error items)))))))

(defn- subtotal
  "Soma de quantidade × preço unitário dos itens, em BigDecimal."
  [items]
  (reduce (fn [acc {:keys [quantity unitPrice]}]
            (.add acc (.multiply (decimal unitPrice) (BigDecimal/valueOf quantity))))
          (decimal 0)
          items))

(defn- item
  [{:keys [externalCode name quantity unitPrice]}]
  {:product-id (when (re-matches #"\d{1,18}" (str externalCode)) (Long/parseLong (str externalCode)))
   :name (str name)
   :quantity quantity
   :unit-price (text-decimal (decimal unitPrice))})

(defn from-event
  "Converte o evento iFood validado em pedido. Recalcula subtotal e total com
  BigDecimal; um total informado divergente é erro. Devolve {:order p} ou
  {:errors [...]}."
  [event]
  (let [errors (order-errors event)]
    (if (seq errors)
      {:errors errors}
      (let [o (:order event)
            sub (subtotal (:items o))
            fee (decimal (get-in o [:total :deliveryFee]))
            total (.add sub fee)
            given (get-in o [:total :orderAmount])]
        (if (and given (not (zero? (.compareTo total (decimal given)))))
          {:errors [(str "total informado " given " difere do calculado " (text-decimal total))]}
          {:order {:ifood-id (str (:id o))
                    :code (str (or (:displayId o) ""))
                    :customer (str (get-in o [:customer :name]))
                    :address (str (get-in o [:delivery :address]))
                    :subtotal (text-decimal sub)
                    :delivery-fee (text-decimal fee)
                    :total (text-decimal total)
                    :ifood-created-at (str (:createdAt event))
                    :items (mapv item (:items o))}})))))
