;; bakery.infra.kafka — adaptador Kafka (kafka-clients) pela ponte JVM.
;;
;; Produtor e consumidor são handles Java. Configuração vai em
;; java.util.Properties (um mapa Clojure chega ao Java como null), tópicos em
;; java.util.List/of, e registros são lidos pelo iterador do ConsumerRecords
;; (seq/doseq sobre um handle derrubam o processo).
;; Sem callbacks para o Java: o envio é síncrono (Future.get com timeout) e o
;; consumo é um laço de poll no próprio processo.
;; Headers entram como byte[] criado no lado Java (Utils/utf8): o construtor
;; RecordHeader(String, ByteBuffer) não casa com o HeapByteBuffer de
;; Charset.encode pela ponte (LIMITATIONS.md, seção 4).
(ns bakery.infra.kafka
  (:import (java.time Duration)
           (java.util List Properties)
           (java.util.concurrent TimeUnit)
           (org.apache.kafka.clients.consumer KafkaConsumer)
           (org.apache.kafka.clients.producer KafkaProducer ProducerRecord)
           (org.apache.kafka.common.utils Utils)))

(def ^:private string-serializer "org.apache.kafka.common.serialization.StringSerializer")
(def ^:private string-deserializer "org.apache.kafka.common.serialization.StringDeserializer")

(defn- properties
  "java.util.Properties a partir de um mapa Clojure string->string."
  [m]
  (let [p (Properties.)]
    (doseq [[k v] m]
      (.setProperty p k (str v)))
    p))

(defn producer
  "KafkaProducer de strings com confirmação de todas as réplicas e
  idempotência. Falha rápido (5 s) se o broker não responder."
  [bootstrap]
  (KafkaProducer. (properties {"bootstrap.servers" bootstrap
                                 "key.serializer" string-serializer
                                 "value.serializer" string-serializer
                                 "acks" "all"
                                 "enable.idempotence" "true"
                                 "max.block.ms" "5000"
                                 "delivery.timeout.ms" "10000"
                                 "request.timeout.ms" "5000"})))

(defn publish!
  "Envia `value` (string) com `key` para `topic` e espera a confirmação
  (até 10 s). Devolve {:topic :partition :offset}. Lança ExecutionException
  ou TimeoutException do Java em falha."
  ([producer topic key value] (publish! producer topic key value {}))
  ([producer topic key value headers]
   (let [record (ProducerRecord. topic key value)]
     (doseq [[k v] headers]
       (when v
         (.add (.headers record) (name k) (Utils/utf8 (str v)))))
     (let [md (.get (.send producer record) 10 TimeUnit/SECONDS)]
       {:topic (.topic md) :partition (.partition md) :offset (.offset md)}))))

(defn header
  "Valor texto do último header `name` de um ConsumerRecord, ou nil."
  [record name]
  (when-let [h (.lastHeader (.headers record) name)]
    (Utils/utf8 (.value h))))

(defn consumer
  "KafkaConsumer de strings no grupo `group`, inscrito em `topic`. Commit
  manual (at-least-once): chame `confirm!` depois de persistir o lote."
  [bootstrap group topic]
  (let [c (KafkaConsumer. (properties {"bootstrap.servers" bootstrap
                                          "group.id" group
                                          "key.deserializer" string-deserializer
                                          "value.deserializer" string-deserializer
                                          "auto.offset.reset" "earliest"
                                          "enable.auto.commit" "false"
                                          "max.poll.records" "50"}))]
    (.subscribe c (List/of topic))
    c))

(defn- record
  [r]
  {:topic (.topic r)
   :partition (.partition r)
   :offset (.offset r)
   :key (.key r)
   :value (.value r)
   :traceparent (header r "traceparent")})

(defn fetch!
  "Faz poll por até `ms` milissegundos e devolve um vetor de registros
  {:topic :partition :offset :key :value}."
  [consumer ms]
  (into [] (map record (.poll consumer (Duration/ofMillis ms)))))

(defn confirm!
  "Commit síncrono dos offsets do último poll."
  [consumer]
  (.commitSync consumer))

(defn close!
  "Fecha produtor ou consumidor (espera até 5 s)."
  [customer]
  (.close customer (Duration/ofSeconds 5)))
