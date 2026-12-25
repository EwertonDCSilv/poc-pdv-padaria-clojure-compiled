;; bakery.http.request-test — testes unitários de bakery.http.request.
(ns bakery.http.request-test
  (:require [bakery.http.request :as request]
            [bakery.test-support :refer [check]]))

(defn- test-request []
  (check "query string decodificada" {:q "pão doce" :msg "created"}
             (request/parse-params "q=p%C3%A3o+doce&msg=created"))
  (check "pares sem nome são ignorados e valor vazio é aceito" {:a ""}
             (request/parse-params "=x&a="))
  (check "separa caminho e query" ["/products" "q=1"] (request/split-path "/products?q=1"))
  (check "requisição enriquecida com formulário"
             {:uri "/products" :query {} :form {:name "Bolo & cia"}}
             (select-keys (request/enrich {:method :post :path "/products"
                                               :headers {:content-type "application/x-www-form-urlencoded"}
                                               :body "name=Bolo+%26+cia"})
                          [:uri :query :form]))
  (check "corpo sem content-type de formulário é ignorado" {}
             (:form (request/enrich {:method :post :path "/x" :headers {} :body "a=1"}))))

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
