;; Cache compartilhado por processos, via Jedis síncrono. Falhas do Redis
;; abrem um intervalo de 5 s sem tentativas; o chamador consulta o banco.
;; A versão vem do PostgreSQL, portanto uma escrita não depende de conseguir
;; invalidar o Redis. Entradas de versões anteriores somem pelo TTL.
(ns bakery.infra.cache
  (:require [bakery.util.json :as json])
  (:import (java.time Instant Duration)
           (java.security MessageDigest)
           (java.nio.charset StandardCharsets)
           (java.util HexFormat)
           (redis.clients.jedis RedisClient ConnectionPoolConfig DefaultJedisClientConfig)))

(defn create [cfg]
  {:url (:redis-url cfg) :prefix (:cache-prefix cfg)
   :active (:cache-enabled cfg) :customer (atom nil) :retry-at (atom 0)
   :counters (atom {:hits 0 :misses 0 :failures 0})})

(defn- now [] (.toEpochMilli (Instant/now)))

(defn active? [cache]
  (and cache (:active cache) (>= (now) @(:retry-at cache))))

(defn gauges [cache]
  (let [c (if cache @(:counters cache) {})]
    [["bakery_cache_hits_total" "Leituras atendidas pelo Redis neste processo." (get c :hits 0) "counter"]
     ["bakery_cache_misses_total" "Leituras calculadas após falta no Redis." (get c :misses 0) "counter"]
     ["bakery_cache_failures_total" "Falhas no Redis; consultas seguem pelo banco." (get c :failures 0) "counter"]]))

(defn close! [cache]
  (when cache
    (when-let [c @(:customer cache)]
      (reset! (:customer cache) nil)
      (try (.close c) (catch Exception _ nil)))))

(defn- customer! [cache]
  (or @(:customer cache)
      (let [pool (ConnectionPoolConfig.)
            b (RedisClient/builder)
            cfg (DefaultJedisClientConfig/builder)]
        (.setMaxTotal pool 2)
        (.setMaxIdle pool 1)
        (.setMaxWait pool (Duration/ofMillis 200))
        (.connectionTimeoutMillis cfg 200)
        (.socketTimeoutMillis cfg 200)
        (.clientConfig b (.build cfg))
        (.fromURI b (:url cache))
        (.poolConfig b pool)
        (reset! (:customer cache) (.build b)))))

(defn- failed! [cache]
  (swap! (:counters cache) update :failures inc)
  (reset! (:retry-at cache) (+ (now) 5000))
  (close! cache))

(defn key
  "Chave opaca e limitada: não expõe filtros, dados pessoais nem credenciais."
  [prefix cache-identity version]
  (let [digest (MessageDigest/getInstance "SHA-256")]
    ;; O ByteBuffer mantém os bytes do identificador na JVM entre encode e update.
    (.update digest (.encode StandardCharsets/UTF_8 (pr-str [cache-identity version])))
    (str prefix ":" (.formatHex (HexFormat/of) (.digest digest)))))

(defn- parse! [cache k decode]
  (try
    (when-let [s (.get (customer! cache) k)]
      (try
        {:value (decode s)}
        (catch Exception _ nil)))
    (catch Exception _ (failed! cache) nil)))

(defn fetch!
  "Consulta cache-aside com TTL em ms. (f) roda uma vez no miss/failure e
  suas exceções propagam. `keep?` permite recusar erros HTTP e cookies."
  ([cache cache-identity version ttl f keep?]
   (fetch! cache cache-identity version ttl f keep? nil))
  ([cache cache-identity version ttl f keep? codec]
   (if-not (active? cache)
     (f)
     (let [[encode decode] (or codec [json/write json/parse])
           k (key (:prefix cache) cache-identity version)
           e (parse! cache k decode)]
       (if e
         (do (swap! (:counters cache) update :hits inc) (:value e))
         (let [v (f)]
           (swap! (:counters cache) update :misses inc)
           (when (and (active? cache) (keep? v))
             (try
               (.psetex (customer! cache) k ttl (encode v))
               (catch Exception _ (failed! cache))))
           v))))))

(defn query
  "Procura `key` em `cache` no instante `now` (ms). Se ausente ou vencida,
  calcula (f) e guarda por `ttl` ms. Devolve {:value v :cache c :new? b}."
  [cache key now ttl f]
  (let [e (get cache key)]
    (if (and e (< now (:expires e)))
      {:value (:value e) :cache cache :new? false}
      (let [v (f)]
        {:value v :cache (assoc cache key {:value v :expires (+ now ttl)}) :new? true}))))
