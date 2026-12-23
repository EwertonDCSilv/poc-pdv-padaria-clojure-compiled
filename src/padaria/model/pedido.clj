;; padaria.model.pedido — pedidos do iFood: validação do evento, totais com
;; BigDecimal (via JVM) e máquina de estados do status.
;;
;; O evento chega como dados Clojure (já convertidos de JSON por padaria.util.json):
;; {:eventId :eventType "PLACED" :createdAt
;;  :order {:id :displayId :customer {:name} :delivery {:address}
;;          :items [{:externalCode :name :quantity :unitPrice}]
;;          :total {:subTotal :deliveryFee :orderAmount}}}
;; Valores monetários são strings decimais exatas ("4.50") ou inteiros.
(ns padaria.model.pedido
  (:require [clojure.string :as str])
  (:import (java.math BigDecimal RoundingMode)))

(def status-validos ["RECEBIDO" "CONFIRMADO" "DESPACHADO" "ENTREGUE" "CANCELADO"])

(def ^:private transicoes
  "Ação -> {:de status-aceitos :para novo-status}."
  {"confirmar" {:de #{"RECEBIDO"} :para "CONFIRMADO"}
   "despachar" {:de #{"CONFIRMADO"} :para "DESPACHADO"}
   "entregar" {:de #{"DESPACHADO"} :para "ENTREGUE"}
   "cancelar" {:de #{"RECEBIDO" "CONFIRMADO"} :para "CANCELADO"}})

(defn transicao
  "Novo status ao aplicar `acao` a um pedido em `status`, ou nil se proibido."
  [status acao]
  (let [t (get transicoes acao)]
    (when (and t (contains? (:de t) status))
      (:para t))))

(defn acoes-possiveis
  "Ações aplicáveis a um pedido em `status`, na ordem de exibição."
  [status]
  (filterv #(transicao status %) ["confirmar" "despachar" "entregar" "cancelar"]))

;; ------------------------------------------------------------- dinheiro

(defn- decimal
  "BigDecimal (handle Java) de uma string decimal ou inteiro, escala 2."
  [v]
  (.setScale (BigDecimal. (str v)) 2 RoundingMode/HALF_UP))

(defn- texto-decimal [bd] (.toPlainString bd))

(defn- valor-monetario? [v]
  (and (some? v) (re-matches #"\d{1,8}(\.\d{1,2})?" (str v))))

;; ------------------------------------------------------------- validação

(defn- erro-item
  [i {:keys [name quantity unitPrice]}]
  (cond
    (str/blank? (str name)) (str "item " i ": nome ausente")
    (not (and (integer? quantity) (pos? quantity))) (str "item " i ": quantidade inválida")
    (not (valor-monetario? unitPrice)) (str "item " i ": preço inválido")
    :else nil))

(defn- erros-pedido
  [evento]
  (let [o (:order evento)
        itens (:items o)]
    (vec (remove nil?
                 (concat
                  [(when-not (= "PLACED" (:eventType evento)) "eventType deve ser PLACED")
                   (when (str/blank? (str (:id o))) "order.id ausente")
                   (when (str/blank? (str (get-in o [:customer :name]))) "cliente ausente")
                   (when (str/blank? (str (get-in o [:delivery :address]))) "endereço ausente")
                   (when-not (re-matches #"\d{4}-\d{2}-\d{2}T.+" (str (:createdAt evento))) "createdAt inválido")
                   (when-not (valor-monetario? (get-in o [:total :deliveryFee])) "taxa de entrega inválida")
                   (when (or (not (vector? itens)) (empty? itens)) "pedido sem itens")]
                  (when (vector? itens) (map-indexed erro-item itens)))))))

(defn- subtotal
  "Soma de quantidade × preço unitário dos itens, em BigDecimal."
  [itens]
  (reduce (fn [acc {:keys [quantity unitPrice]}]
            (.add acc (.multiply (decimal unitPrice) (BigDecimal/valueOf quantity))))
          (decimal 0)
          itens))

(defn- item
  [{:keys [externalCode name quantity unitPrice]}]
  {:produto-id (when (re-matches #"\d{1,18}" (str externalCode)) (Long/parseLong (str externalCode)))
   :nome (str name)
   :quantidade quantity
   :preco-unitario (texto-decimal (decimal unitPrice))})

(defn de-evento
  "Converte o evento iFood validado em pedido. Recalcula subtotal e total com
  BigDecimal; um total informado divergente é erro. Devolve {:pedido p} ou
  {:erros [...]}."
  [evento]
  (let [erros (erros-pedido evento)]
    (if (seq erros)
      {:erros erros}
      (let [o (:order evento)
            sub (subtotal (:items o))
            taxa (decimal (get-in o [:total :deliveryFee]))
            total (.add sub taxa)
            informado (get-in o [:total :orderAmount])]
        (if (and informado (not (zero? (.compareTo total (decimal informado)))))
          {:erros [(str "total informado " informado " difere do calculado " (texto-decimal total))]}
          {:pedido {:ifood-id (str (:id o))
                    :codigo (str (or (:displayId o) ""))
                    :cliente (str (get-in o [:customer :name]))
                    :endereco (str (get-in o [:delivery :address]))
                    :subtotal (texto-decimal sub)
                    :taxa-entrega (texto-decimal taxa)
                    :total (texto-decimal total)
                    :criado-no-ifood (str (:createdAt evento))
                    :itens (mapv item (:items o))}})))))
