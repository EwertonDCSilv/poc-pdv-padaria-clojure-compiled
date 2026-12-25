;; bakery.infra.events — produtor Kafka preguiçoso compartilhado pelo processo.
;;
;; O KafkaProducer só é criado no primeiro envio, então o servidor web não
;; conecta no Kafka (nem sobe a JVM por isso) até alguém mudar um status.
(ns bakery.infra.events
  (:require [bakery.infra.kafka :as kafka]))

(defn create
  "Descritor de publicação para o broker `bootstrap`."
  [bootstrap]
  {:bootstrap bootstrap :producer (atom nil)})

(defn- producer!
  [ev]
  (or @(:producer ev)
      (reset! (:producer ev) (kafka/producer (:bootstrap ev)))))

(defn publish!
  "Publica `value` em `topic` com `key` e espera a confirmação. `headers`
  é um mapa nome->texto (por exemplo {\"traceparent\" ...}); nil é omitido."
  ([ev topic key value] (publish! ev topic key value {}))
  ([ev topic key value headers]
   (kafka/publish! (producer! ev) topic key value headers)))

(defn attempt-publish!
  "Como publicar!, mas devolve {:error msg} em vez de lançar (Kafka fora do ar
  não deve derrubar a requisição HTTP)."
  [ev topic key value]
  (try
    (publish! ev topic key value)
    (catch Exception e
      {:error (or (ex-message e) (.getMessage e) "erro desconhecido")})))

(defn close!
  [ev]
  (when-let [p @(:producer ev)]
    (reset! (:producer ev) nil)
    (kafka/close! p)))
