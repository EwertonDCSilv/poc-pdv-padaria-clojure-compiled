;; padaria.services.ifood — integração de pedidos do iFood por Kafka.
;;
;; Simulação: o iFood real entrega pedidos por API HTTP (polling/webhook); aqui
;; um gateway hipotético publica cada pedido como evento JSON no tópico
;; `ifood.pedidos` (chave = id do pedido). Este namespace monta eventos de
;; teste e processa mensagens recebidas: JSON -> evento -> pedido -> banco.
(ns padaria.services.ifood
  (:require [clojure.string :as str]
            [padaria.util.formato :as formato]
            [padaria.util.json :as json]
            [padaria.model.pedido :as pedido]
            [padaria.repository.pedidos :as pedidos])
  (:import (java.util UUID)
           (java.util.concurrent ThreadLocalRandom)))

(def topico-pedidos "ifood.pedidos")
(def topico-dlq "ifood.pedidos.dlq")
(def topico-status "padaria.pedidos.status")

(def ^:private clientes ["Ana Souza" "Bruno Lima" "Carla Dias" "Diego Rocha" "Elisa Nunes"])
(def ^:private ruas ["Rua das Flores, 120" "Av. Brasil, 1500" "Rua do Sol, 45" "Al. Santos, 9"])

(defn- sortear
  "Inteiro em [0, n) com ThreadLocalRandom."
  [n]
  (.nextInt (ThreadLocalRandom/current) (int n)))

(defn- escolher [xs] (nth xs (sortear (count xs))))

(defn- embaralhar
  "Fisher-Yates (o compilador ainda não tem `shuffle`)."
  [xs]
  (loop [v (vec xs)
         i (dec (count v))]
    (if (pos? i)
      (let [j (sortear (inc i))]
        (recur (assoc v i (nth v j) j (nth v i)) (dec i)))
      v)))

(defn- item-simulado
  [produto]
  {:externalCode (str (:id produto))
   :name (:nome produto)
   :quantity (inc (sortear 4))
   :unitPrice (json/decimal (:preco produto))})

(defn evento-simulado
  "Evento PLACED com 1 a 3 itens sorteados de `produtos` (mapas do
  repositório). Os valores monetários vão como números JSON exatos."
  [produtos]
  (let [itens (mapv item-simulado (take (inc (sortear 3)) (embaralhar produtos)))
        subtotal (reduce (fn [acc {:keys [quantity unitPrice]}]
                           (.add acc (.multiply unitPrice (java.math.BigDecimal/valueOf quantity))))
                         (json/decimal "0")
                         itens)
        taxa (json/decimal "5.99")
        id (str (UUID/randomUUID))]
    {:eventId (str (UUID/randomUUID))
     :eventType "PLACED"
     :createdAt (formato/agora-iso)
     :order {:id id
             :displayId (str (+ 1000 (sortear 9000)))
             :customer {:name (escolher clientes)}
             :delivery {:address (escolher ruas)}
             :items itens
             :total {:subTotal subtotal
                     :deliveryFee taxa
                     :orderAmount (.add subtotal taxa)}}}))

(defn chave-e-json
  "[chave valor-json] de um evento, prontos para publicar."
  [evento]
  [(get-in evento [:order :id]) (json/escrever evento)])

(defn- ler-evento
  "{:evento e} ou {:erros [...]} a partir do texto da mensagem."
  [texto]
  (try
    (let [e (json/ler texto)]
      (if (map? e) {:evento e} {:erros ["mensagem não é um objeto JSON"]}))
    (catch Exception ex
      ;; ex-message devolve nil para exceções Java que sobrescrevem
      ;; getMessage() (JsonEOFException): cai para .getMessage.
      (let [msg (or (ex-message ex) (.getMessage ex) "")]
        {:erros [(str "JSON inválido: " (first (str/split-lines msg)))]}))))

(defn processar!
  "Processa um registro Kafka {:valor :particao :offset}. Devolve
  {:resultado :novo :id n :pedido p}, {:resultado :duplicado :pedido p} ou
  {:resultado :invalido :erros [...]}. Erros de banco propagam."
  [db registro]
  (let [{:keys [evento erros]} (ler-evento (:valor registro))
        {:keys [pedido] :as r} (if evento (pedido/de-evento evento) {:erros erros})]
    (if pedido
      (if-let [id (pedidos/registrar! db pedido registro)]
        {:resultado :novo :id id :pedido pedido}
        {:resultado :duplicado :pedido pedido})
      {:resultado :invalido :erros (:erros r)})))

(defn mensagem-dlq
  "JSON da mensagem para a dead letter queue: erros + mensagem original."
  [registro erros]
  (json/escrever {:erros erros
                  :origem {:topico (:topico registro) :particao (:particao registro)
                           :offset (:offset registro)}
                  :mensagem (:valor registro)}))

(defn evento-status
  "JSON do evento de mudança de status publicado para o iFood."
  [ifood-id status]
  (json/escrever {:orderId ifood-id :status status :at (formato/agora-iso)}))
