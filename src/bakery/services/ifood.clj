;; bakery.services.ifood — integração de pedidos do iFood por Kafka.
;;
;; Simulação: o iFood real entrega pedidos por API HTTP (polling/webhook); aqui
;; um gateway hipotético publica cada pedido como evento JSON no tópico
;; `ifood.orders` (chave = id do pedido). Este namespace monta eventos de
;; teste e processa mensagens recebidas: JSON -> evento -> pedido -> banco.
(ns bakery.services.ifood
  (:require [clojure.string :as str]
            [bakery.util.format :as format]
            [bakery.util.json :as json]
            [bakery.model.order :as order]
            [bakery.repository.orders :as orders])
  (:import (java.util UUID)
           (java.util.concurrent ThreadLocalRandom)))

(def topic-orders "ifood.orders")
(def topic-dlq "ifood.orders.dlq")
(def topic-status "bakery.orders.status")

(def ^:private customers ["Ana Souza" "Bruno Lima" "Carla Dias" "Diego Rocha" "Elisa Nunes"])
(def ^:private streets ["Rua das Flores, 120" "Av. Brasil, 1500" "Rua do Sol, 45" "Al. Santos, 9"])

(defn- pick
  "Inteiro em [0, n) com ThreadLocalRandom."
  [n]
  (.nextInt (ThreadLocalRandom/current) (int n)))

(defn- choose [xs] (nth xs (pick (count xs))))

(defn- scramble
  "Fisher-Yates (o compilador ainda não tem `shuffle`)."
  [xs]
  (loop [v (vec xs)
         i (dec (count v))]
    (if (pos? i)
      (let [j (pick (inc i))]
        (recur (assoc v i (nth v j) j (nth v i)) (dec i)))
      v)))

(defn- simulated-item
  [product]
  {:externalCode (str (:id product))
   :name (:name product)
   :quantity (inc (pick 4))
   :unitPrice (json/decimal (:price product))})

(defn simulated-event
  "Evento PLACED com 1 a 3 itens sorteados de `products` (mapas do
  repositório). Os valores monetários vão como números JSON exatos."
  [products]
  (let [items (mapv simulated-item (take (inc (pick 3)) (scramble products)))
        subtotal (reduce (fn [acc {:keys [quantity unitPrice]}]
                           (.add acc (.multiply unitPrice (java.math.BigDecimal/valueOf quantity))))
                         (json/decimal "0")
                         items)
        fee (json/decimal "5.99")
        id (str (UUID/randomUUID))]
    {:eventId (str (UUID/randomUUID))
     :eventType "PLACED"
     :createdAt (format/now-iso)
     :order {:id id
             :displayId (str (+ 1000 (pick 9000)))
             :customer {:name (choose customers)}
             :delivery {:address (choose streets)}
             :items items
             :total {:subTotal subtotal
                     :deliveryFee fee
                     :orderAmount (.add subtotal fee)}}}))

(defn key-and-json
  "[chave valor-json] de um evento, prontos para publicar."
  [event]
  [(get-in event [:order :id]) (json/write event)])

(defn- parse-event
  "{:event e} ou {:errors [...]} a partir do texto da mensagem."
  [text]
  (try
    (let [e (json/parse text)]
      (if (map? e) {:event e} {:errors ["mensagem não é um objeto JSON"]}))
    (catch Exception ex
      ;; ex-message devolve nil para exceções Java que sobrescrevem
      ;; getMessage() (JsonEOFException): cai para .getMessage.
      (let [msg (or (ex-message ex) (.getMessage ex) "")]
        {:errors [(str "JSON inválido: " (first (str/split-lines msg)))]}))))

(defn process!
  "Processa um registro Kafka {:value :partition :offset}. Devolve
  {:result :new :id n :order p}, {:result :duplicate :order p} ou
  {:result :invalid :errors [...]}. Erros de banco propagam."
  [db record]
  (let [{:keys [event errors]} (parse-event (:value record))
        {:keys [order] :as r} (if event (order/from-event event) {:errors errors})]
    (if order
      (if-let [id (orders/record! db order record)]
        {:result :new :id id :order order}
        {:result :duplicate :order order})
      {:result :invalid :errors (:errors r)})))

(defn dlq-message
  "JSON da mensagem para a dead letter queue: erros + mensagem original."
  [record errors]
  (json/write {:errors errors
                  :origin {:topic (:topic record) :partition (:partition record)
                           :offset (:offset record)}
                  :message (:value record)}))

(defn event-status
  "JSON do evento de mudança de status publicado para o iFood."
  [ifood-id status]
  (json/write {:orderId ifood-id :status status :at (format/now-iso)}))
