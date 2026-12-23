;; Cache compartilhado por processos, via Jedis síncrono. Falhas do Redis
;; abrem um intervalo de 5 s sem tentativas; o chamador consulta o banco.
;; A versão vem do PostgreSQL, portanto uma escrita não depende de conseguir
;; invalidar o Redis. Entradas de versões anteriores somem pelo TTL.
(ns padaria.infra.cache
  (:require [padaria.util.json :as json])
  (:import (java.time Instant Duration)
           (java.security MessageDigest)
           (java.nio.charset StandardCharsets)
           (java.util HexFormat)
           (redis.clients.jedis RedisClient ConnectionPoolConfig DefaultJedisClientConfig)))

(defn criar [cfg]
  {:url (:redis-url cfg) :prefixo (:cache-prefixo cfg)
   :ativo (:cache-ativo cfg) :cliente (atom nil) :retentar-em (atom 0)
   :contadores (atom {:acertos 0 :faltas 0 :falhas 0})})

(defn- agora [] (.toEpochMilli (Instant/now)))

(defn ativo? [cache]
  (and cache (:ativo cache) (>= (agora) @(:retentar-em cache))))

(defn medidores [cache]
  (let [c (if cache @(:contadores cache) {})]
    [["padaria_cache_acertos_total" "Leituras atendidas pelo Redis neste processo." (get c :acertos 0) "counter"]
     ["padaria_cache_faltas_total" "Leituras calculadas após falta no Redis." (get c :faltas 0) "counter"]
     ["padaria_cache_falhas_total" "Falhas no Redis; consultas seguem pelo banco." (get c :falhas 0) "counter"]]))

(defn fechar! [cache]
  (when cache
    (when-let [c @(:cliente cache)]
      (reset! (:cliente cache) nil)
      (try (.close c) (catch Exception _ nil)))))

(defn- cliente! [cache]
  (or @(:cliente cache)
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
        (reset! (:cliente cache) (.build b)))))

(defn- falhou! [cache]
  (swap! (:contadores cache) update :falhas inc)
  (reset! (:retentar-em cache) (+ (agora) 5000))
  (fechar! cache))

(defn chave
  "Chave opaca e limitada: não expõe filtros, dados pessoais nem credenciais."
  [prefixo identidade versao]
  (let [digest (MessageDigest/getInstance "SHA-256")]
    ;; O ByteBuffer mantém os bytes do identificador na JVM entre encode e update.
    (.update digest (.encode StandardCharsets/UTF_8 (pr-str [identidade versao])))
    (str prefixo ":" (.formatHex (HexFormat/of) (.digest digest)))))

(defn- ler! [cache k decodificar]
  (try
    (when-let [s (.get (cliente! cache) k)]
      (try
        {:valor (decodificar s)}
        (catch Exception _ nil)))
    (catch Exception _ (falhou! cache) nil)))

(defn buscar!
  "Consulta cache-aside com TTL em ms. (f) roda uma vez no miss/falha e
  suas exceções propagam. `guardar?` permite recusar erros HTTP e cookies."
  ([cache identidade versao ttl f guardar?]
   (buscar! cache identidade versao ttl f guardar? nil))
  ([cache identidade versao ttl f guardar? codec]
   (if-not (ativo? cache)
     (f)
     (let [[codificar decodificar] (or codec [json/escrever json/ler])
           k (chave (:prefixo cache) identidade versao)
           e (ler! cache k decodificar)]
       (if e
         (do (swap! (:contadores cache) update :acertos inc) (:valor e))
         (let [v (f)]
           (swap! (:contadores cache) update :faltas inc)
           (when (and (ativo? cache) (guardar? v))
             (try
               (.psetex (cliente! cache) k ttl (codificar v))
               (catch Exception _ (falhou! cache))))
           v))))))

(defn consultar
  "Procura `chave` em `cache` no instante `agora` (ms). Se ausente ou vencida,
  calcula (f) e guarda por `ttl` ms. Devolve {:valor v :cache c :novo? b}."
  [cache chave agora ttl f]
  (let [e (get cache chave)]
    (if (and e (< agora (:expira e)))
      {:valor (:valor e) :cache cache :novo? false}
      (let [v (f)]
        {:valor v :cache (assoc cache chave {:valor v :expira (+ agora ttl)}) :novo? true}))))
