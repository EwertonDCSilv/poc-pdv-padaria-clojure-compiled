;; padaria.infra.eventos — produtor Kafka preguiçoso compartilhado pelo processo.
;;
;; O KafkaProducer só é criado no primeiro envio, então o servidor web não
;; conecta no Kafka (nem sobe a JVM por isso) até alguém mudar um status.
(ns padaria.infra.eventos
  (:require [padaria.infra.kafka :as kafka]))

(defn criar
  "Descritor de publicação para o broker `bootstrap`."
  [bootstrap]
  {:bootstrap bootstrap :produtor (atom nil)})

(defn- produtor!
  [ev]
  (or @(:produtor ev)
      (reset! (:produtor ev) (kafka/produtor (:bootstrap ev)))))

(defn publicar!
  "Publica `valor` em `topico` com `chave` e espera a confirmação. `headers`
  é um mapa nome->texto (por exemplo {\"traceparent\" ...}); nil é omitido."
  ([ev topico chave valor] (publicar! ev topico chave valor {}))
  ([ev topico chave valor headers]
   (kafka/publicar! (produtor! ev) topico chave valor headers)))

(defn tentar-publicar!
  "Como publicar!, mas devolve {:erro msg} em vez de lançar (Kafka fora do ar
  não deve derrubar a requisição HTTP)."
  [ev topico chave valor]
  (try
    (publicar! ev topico chave valor)
    (catch Exception e
      {:erro (or (ex-message e) (.getMessage e) "erro desconhecido")})))

(defn fechar!
  [ev]
  (when-let [p @(:produtor ev)]
    (reset! (:produtor ev) nil)
    (kafka/fechar! p)))
