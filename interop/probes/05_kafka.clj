(ns probes.05-kafka
  (:require [sonda :refer [caso]])
  (:import (java.util Properties Collections UUID)
           (java.time Duration)
           (java.util.concurrent TimeUnit)
           (org.apache.kafka.clients.producer KafkaProducer ProducerRecord)
           (org.apache.kafka.clients.consumer KafkaConsumer)))

(def bootstrap "127.0.0.1:9094")
(def topico "ifood.pedidos.dlq")

(defn props [m]
  (let [p (Properties.)]
    (doseq [[k v] m] (.setProperty p k v))
    p))

(def props-produtor
  {"bootstrap.servers" bootstrap
   "key.serializer" "org.apache.kafka.common.serialization.StringSerializer"
   "value.serializer" "org.apache.kafka.common.serialization.StringSerializer"
   "acks" "all"})

(def chave (str "sonda-" (UUID/randomUUID)))

(caso "doto Properties" #(.getProperty (doto (Properties.) (.setProperty "a" "1")) "a"))
(caso "KafkaProducer + send + Future.get(timeout)"
      #(let [p (KafkaProducer. (props props-produtor))]
         (try
           (let [md (.get (.send p (ProducerRecord. topico chave "{\"sonda\":true}")) 10 TimeUnit/SECONDS)]
             [(.topic md) (>= (.offset md) 0)])
           (finally (.close p)))))
(caso "KafkaProducer com mapa nativo (Map<String,Object>)"
      #(let [p (KafkaProducer. props-produtor)] (.close p) :ok))
(caso "KafkaConsumer subscribe singletonList + poll + iterator"
      #(let [c (KafkaConsumer. (props {"bootstrap.servers" bootstrap
                                        "group.id" (str "sonda-" (UUID/randomUUID))
                                        "auto.offset.reset" "earliest"
                                        "enable.auto.commit" "false"
                                        "key.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"
                                        "value.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"}))]
         (try
           (.subscribe c (Collections/singletonList topico))
           (loop [tentativas 0 achou false]
             (if (or achou (> tentativas 20))
               achou
               (let [rs (.poll c (Duration/ofMillis 500))
                     it (.iterator rs)
                     visto (loop [v false] (if (.hasNext it) (let [k (.key (.next it))] (recur (or v (= chave k)))) v))]
                 (recur (inc tentativas) visto))))
           (finally (.close c)))))
(caso "subscribe com vetor nativo"
      #(let [c (KafkaConsumer. (props {"bootstrap.servers" bootstrap "group.id" "sonda-vetor"
                                        "key.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"
                                        "value.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"}))]
         (try (.subscribe c [topico]) :ok (finally (.close c)))))
(caso "with-open em KafkaProducer"
      #(with-open [p (KafkaProducer. (props props-produtor))] (str (.metrics p) "") :fechado))
(caso "broker inexistente -> exceção capturável"
      #(let [p (KafkaProducer. (props (assoc props-produtor "bootstrap.servers" "127.0.0.1:1"
                                             "max.block.ms" "1500")))]
         (try (.get (.send p (ProducerRecord. topico "x")) 3 TimeUnit/SECONDS) :sem-erro
              (catch Exception e (str "capturado: " (.getName (.getClass e))))
              (finally (.close p (Duration/ofMillis 100))))))
