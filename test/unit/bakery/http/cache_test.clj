;; bakery.http.cache-test — testes unitários de bakery.http.cache.
(ns bakery.http.cache-test
  (:require [clojure.string :as str]
            [bakery.http.cache :as cache]
            [bakery.util.json :as json]
            [bakery.test-support :refer [check]]))

(defn- test-cache-body []
  (let [response {:status 200 :headers {:content-type "text/html" :x-test "João"}
                  :body ""}
        body (str "\n{\"ação\":\"🥐\"}\n\u0000" (apply str (repeat 70000 "x")))]
    (check "codec preserva corpo vazio e metadados Unicode" response
               (cache/decode (cache/encode response)))
    (let [response (assoc response :body body)
          inbound (cache/encode response)]
      (check "codec preserva corpo opaco grande com Unicode, quebra de linha e NUL"
                 response (cache/decode inbound))
      (check "entrada guarda o corpo sem escapes JSON" true (str/ends-with? inbound body))
      (check "codec recusa formato antigo, truncamento e cookie"
                 [:invalid :invalid :invalid]
                 (mapv #(try (cache/decode %) (catch Exception _ :invalid))
                       [(json/write response)
                        (subs inbound 0 (dec (count inbound)))
                        (cache/encode (assoc-in response [:headers :Set-Cookie] "session=x"))])))))

(defn- test-private-cache []
  (let [req {:method :get :uri "/products" :query {:q "pão"}
             :headers {:accept "application/json"}
             :user {:id 1 :role "admin" :terminal_id 2}}
        k (cache/cache-identity req)]
    (check "cache privado só permite GET autenticado da lista explícita" [true false false false]
               [(cache/eligible? req) (cache/eligible? (assoc req :method :post))
                (cache/eligible? (dissoc req :user)) (cache/eligible? (assoc req :uri "/account"))])
    (check "cache separa usuário, papel, terminal, filtros e HTML/JSON" [false false false false false]
               (mapv #(= k (cache/cache-identity %))
                     [(assoc-in req [:user :id] 9) (assoc-in req [:user :role] "clerk")
                      (assoc-in req [:user :terminal_id] 8) (assoc req :query {:q "café"})
                      (assoc req :headers {:accept "text/html"})]))
    (check "cache recusa erro, redirecionamento e cookie" [true false false false]
               (mapv cache/keep? [{:status 200} {:status 403} {:status 303}
                                    {:status 200 :headers {:set-cookie "secret"}}]))))

(defn run-tests
  "Executa os testes de bakery.http.cache."
  []
  (test-cache-body)
  (test-private-cache))
