(ns probes.05-kafka
  (:require [probe :refer [check-case]])
  (:import (java.util Properties Collections UUID)
           (java.time Duration)
           (java.util.concurrent TimeUnit)
           (org.apache.kafka.clients.producer KafkaProducer ProducerRecord)
           (org.apache.kafka.clients.consumer KafkaConsumer)))

(def bootstrap "127.0.0.1:9094")
(def topic "ifood.orders.dlq")

(defn props [m]
  (let [p (Properties.)]
    (doseq [[k v] m] (.setProperty p k v))
    p))

(def producer-props
  {"bootstrap.servers" bootstrap
   "key.serializer" "org.apache.kafka.common.serialization.StringSerializer"
   "value.serializer" "org.apache.kafka.common.serialization.StringSerializer"
   "acks" "all"})

(def record-key (str "probe-" (UUID/randomUUID)))

(check-case "doto Properties" #(.getProperty (doto (Properties.) (.setProperty "a" "1")) "a"))
(check-case "KafkaProducer + send + Future.get(timeout)"
      #(let [p (KafkaProducer. (props producer-props))]
         (try
           (let [md (.get (.send p (ProducerRecord. topic record-key "{\"probe\":true}")) 10 TimeUnit/SECONDS)]
             [(.topic md) (>= (.offset md) 0)])
           (finally (.close p)))))
(check-case "KafkaProducer com mapa nativo (Map<String,Object>)"
      #(let [p (KafkaProducer. producer-props)] (.close p) :ok))
(check-case "KafkaConsumer subscribe singletonList + poll + iterator"
      #(let [c (KafkaConsumer. (props {"bootstrap.servers" bootstrap
                                        "group.id" (str "probe-" (UUID/randomUUID))
                                        "auto.offset.reset" "earliest"
                                        "enable.auto.commit" "false"
                                        "key.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"
                                        "value.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"}))]
         (try
           (.subscribe c (Collections/singletonList topic))
           (loop [attempts 0 found false]
             (if (or found (> attempts 20))
               found
               (let [rs (.poll c (Duration/ofMillis 500))
                     it (.iterator rs)
                     seen (loop [v false] (if (.hasNext it) (let [k (.key (.next it))] (recur (or v (= record-key k)))) v))]
                 (recur (inc attempts) seen))))
           (finally (.close c)))))
(check-case "subscribe com vetor nativo"
      #(let [c (KafkaConsumer. (props {"bootstrap.servers" bootstrap "group.id" "probe-vector"
                                        "key.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"
                                        "value.deserializer" "org.apache.kafka.common.serialization.StringDeserializer"}))]
         (try (.subscribe c [topic]) :ok (finally (.close c)))))
(check-case "with-open em KafkaProducer"
      #(with-open [p (KafkaProducer. (props producer-props))] (str (.metrics p) "") :closed))
(check-case "broker inexistente -> exceção capturável"
      #(let [p (KafkaProducer. (props (assoc producer-props "bootstrap.servers" "127.0.0.1:1"
                                             "max.block.ms" "1500")))]
         (try (.get (.send p (ProducerRecord. topic "x")) 3 TimeUnit/SECONDS) :no-error
              (catch Exception e (str "capturado: " (.getName (.getClass e))))
              (finally (.close p (Duration/ofMillis 100))))))
