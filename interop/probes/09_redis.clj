(ns probes.09-redis
  (:require [probe :refer [check-case]])
  (:import (redis.clients.jedis RedisClient DefaultJedisClientConfig)
           (java.util UUID)))

(check-case "Jedis RedisClient: timeout, SET PX, GET, PTTL e close"
      #(let [cfg (DefaultJedisClientConfig/builder)
             b (RedisClient/builder)
             k (str "bakery:probe:" (UUID/randomUUID))]
         (.timeoutMillis cfg 200)
         (.clientConfig b (.build cfg))
         (.fromURI b (or (System/getenv "REDIS_URL") "redis://127.0.0.1:6380/0"))
         (let [c (.build b)]
           (try
             (.psetex c k 1000 "bridge-ok")
             (let [v (.get c k) ttl (.pttl c k)]
               (when-not (and (= "bridge-ok" v) (pos? ttl) (<= ttl 1000))
                 (throw (ex-info "Redis não preservou valor/TTL" {})))
               [v ttl])
             (finally (.close c))))))
