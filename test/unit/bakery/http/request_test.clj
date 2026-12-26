;; bakery.http.request-test — testes unitários de bakery.http.request.
(ns bakery.http.request-test
  (:require [bakery.http.request :as request]
            [bakery.test-support :refer [check]]))

(defn- json-post [body]
  (request/enrich {:method :post :path "/api/products?x=1"
                   :headers {:content-type "application/json"} :body body}))

(defn- test-request []
  (check "query string decodificada" {:q "pão doce" :status "PAID"}
             (request/parse-params "q=p%C3%A3o+doce&status=PAID"))
  (check "pares sem nome são ignorados e valor vazio é aceito" {:a ""}
             (request/parse-params "=x&a="))
  (check "separa caminho e query" ["/products" "q=1"] (request/split-path "/products?q=1"))
  (check "corpo JSON vira :input com valores em texto"
             {:uri "/api/products" :query {:x "1"} :input {:name "Bolo & cia" :stock "3" :price "4.50" :active "true"}}
             (select-keys (json-post "{\"name\":\"Bolo & cia\",\"stock\":3,\"price\":4.50,\"active\":true,\"note\":null}")
                          [:uri :query :input]))
  (check "lista de objetos simples é aceita (itens da venda)"
             [{:product_id "7" :quantity "2"}]
             (:items (:input (json-post "{\"items\":[{\"product_id\":7,\"quantity\":2}]}"))))
  (check "corpo que não é objeto de campos simples é inválido" [true true true false]
             (mapv #(:invalid-json? (json-post %))
                   ["{\"a\":" "[1,2]" "{\"a\":{\"b\":1}}" ""]))
  (check "GET não lê corpo" {}
             (:input (request/enrich {:method :get :path "/x" :headers {} :body "{\"a\":1}"})))
  (check "DELETE e PUT leem corpo JSON" ["1" "2"]
             [(get-in (request/enrich {:method :put :path "/x" :body "{\"a\":1}"}) [:input :a])
              (get-in (request/enrich {:method :delete :path "/x" :body "{\"a\":2}"}) [:input :a])]))

(defn- test-cookies []
  (check "cookies separados por ponto e vírgula" {"a" "1" "bakery_session" "abc=="}
             (request/parse-cookies "a=1;  bakery_session=abc=="))
  (check "header ausente" {} (request/parse-cookies nil))
  (check "cookie chega em :cookies" "t"
             (get-in (request/enrich {:method :get :path "/" :headers {:cookie "s=t"}}) [:cookies "s"])))

(defn run-tests
  "Executa os testes de bakery.http.request."
  []
  (test-request)
  (test-cookies))
