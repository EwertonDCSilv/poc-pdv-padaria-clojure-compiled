;; padaria.infra.kafka — adaptador Kafka (kafka-clients) pela ponte JVM.
;;
;; Produtor e consumidor são handles Java. Configuração vai em
;; java.util.Properties (um mapa Clojure chega ao Java como null), tópicos em
;; java.util.List/of, e registros são lidos pelo iterador do ConsumerRecords
;; (seq/doseq sobre um handle derrubam o processo).
;; Sem callbacks para o Java: o envio é síncrono (Future.get com timeout) e o
;; consumo é um laço de poll no próprio processo.
;; Headers entram como byte[] criado no lado Java (Utils/utf8): o construtor
;; RecordHeader(String, ByteBuffer) não casa com o HeapByteBuffer de
;; Charset.encode pela ponte (LIMITACOES.md, seção 4).
(ns padaria.infra.kafka
  (:import (java.time Duration)
           (java.util List Properties)
           (java.util.concurrent TimeUnit)
           (org.apache.kafka.clients.consumer KafkaConsumer)
           (org.apache.kafka.clients.producer KafkaProducer ProducerRecord)
           (org.apache.kafka.common.utils Utils)))

(def ^:private string-serializer "org.apache.kafka.common.serialization.StringSerializer")
(def ^:private string-deserializer "org.apache.kafka.common.serialization.StringDeserializer")

(defn- propriedades
  "java.util.Properties a partir de um mapa Clojure string->string."
  [m]
  (let [p (Properties.)]
    (doseq [[k v] m]
      (.setProperty p k (str v)))
    p))

(defn produtor
  "KafkaProducer de strings com confirmação de todas as réplicas e
  idempotência. Falha rápido (5 s) se o broker não responder."
  [bootstrap]
  (KafkaProducer. (propriedades {"bootstrap.servers" bootstrap
                                 "key.serializer" string-serializer
                                 "value.serializer" string-serializer
                                 "acks" "all"
                                 "enable.idempotence" "true"
                                 "max.block.ms" "5000"
                                 "delivery.timeout.ms" "10000"
                                 "request.timeout.ms" "5000"})))

(defn publicar!
  "Envia `valor` (string) com `chave` para `topico` e espera a confirmação
  (até 10 s). Devolve {:topico :particao :offset}. Lança ExecutionException
  ou TimeoutException do Java em falha."
  ([produtor topico chave valor] (publicar! produtor topico chave valor {}))
  ([produtor topico chave valor headers]
   (let [registro (ProducerRecord. topico chave valor)]
     (doseq [[k v] headers]
       (when v
         (.add (.headers registro) (name k) (Utils/utf8 (str v)))))
     (let [md (.get (.send produtor registro) 10 TimeUnit/SECONDS)]
       {:topico (.topic md) :particao (.partition md) :offset (.offset md)}))))

(defn header
  "Valor texto do último header `nome` de um ConsumerRecord, ou nil."
  [registro nome]
  (when-let [h (.lastHeader (.headers registro) nome)]
    (Utils/utf8 (.value h))))

(defn consumidor
  "KafkaConsumer de strings no grupo `grupo`, inscrito em `topico`. Commit
  manual (at-least-once): chame `confirmar!` depois de persistir o lote."
  [bootstrap grupo topico]
  (let [c (KafkaConsumer. (propriedades {"bootstrap.servers" bootstrap
                                          "group.id" grupo
                                          "key.deserializer" string-deserializer
                                          "value.deserializer" string-deserializer
                                          "auto.offset.reset" "earliest"
                                          "enable.auto.commit" "false"
                                          "max.poll.records" "50"}))]
    (.subscribe c (List/of topico))
    c))

(defn- registro
  [r]
  {:topico (.topic r)
   :particao (.partition r)
   :offset (.offset r)
   :chave (.key r)
   :valor (.value r)
   :traceparent (header r "traceparent")})

(defn buscar!
  "Faz poll por até `ms` milissegundos e devolve um vetor de registros
  {:topico :particao :offset :chave :valor}."
  [consumidor ms]
  (into [] (map registro (.poll consumidor (Duration/ofMillis ms)))))

(defn confirmar!
  "Commit síncrono dos offsets do último poll."
  [consumidor]
  (.commitSync consumidor))

(defn fechar!
  "Fecha produtor ou consumidor (espera até 5 s)."
  [cliente]
  (.close cliente (Duration/ofSeconds 5)))
