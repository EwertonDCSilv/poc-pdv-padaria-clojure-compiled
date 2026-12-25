;; bakery.http.cache-test — e2e de bakery.http.cache. Redis real: corpo das respostas HTTP em cache.
(ns bakery.http.cache-test
  (:require [bakery.infra.cache :as cache]
            [bakery.http.cache :as http-cache]
            [bakery.test-support :refer [check]]))

(defn- test-http-body [cfg]
  (let [a (cache/create cfg)
        b (cache/create cfg)
        n (atom 0)
        response {:status 200 :headers {:content-type "application/json"}
                  :body "{\"ação\":\"🥐\"}\n\u0000"}
        codec [http-cache/encode http-cache/decode]
        compute #(do (swap! n inc) response)
        parse #(cache/fetch! % :http-body "1" 5000 compute http-cache/keep? codec)
        key (cache/key (:cache-prefix cfg) :http-body "1")]
    (try
      (check "resposta HTTP consultada na origem" response (parse a))
      (check "Redis preserva corpo bruto com Unicode e NUL" response (parse b))
      (check "segundo cliente atende pelo cache HTTP" 1 @n)
      (.psetex @(:customer a) key 5000 "entrada truncada")
      (check "entrada inválida consulta a origem" response (parse b))
      (check "entrada inválida é substituída sem suspender o Redis" response (parse a))
      (check "apenas um recálculo após entrada inválida" 2 @n)
      (finally (cache/close! a) (cache/close! b)))))

(defn run-tests
  "Executa os testes e2e de bakery.http.cache com a configuração `cfg`."
  [cfg]
  (test-http-body cfg))
