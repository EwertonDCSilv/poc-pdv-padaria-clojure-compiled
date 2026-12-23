;; bakery.http.response-test — testes unitários de bakery.http.response.
(ns bakery.http.response-test
  (:require [bakery.http.response :as resp]
            [bakery.util.json :as json]
            [bakery.test-support :refer [check]]))

(defn- test-set-cookie []
  (check "Set-Cookie com atributos de segurança"
             "s=v; Path=/; HttpOnly; SameSite=Lax; Max-Age=60"
             (get-in (resp/with-cookie (resp/redirect "/") "s" "v" 60) [:headers :set-cookie]))
  (check "apagar cookie usa Max-Age=0" true
             (boolean (re-find #"^s=; .*Max-Age=0$"
                               (get-in (resp/delete-cookie (resp/redirect "/") "s") [:headers :set-cookie])))))

(defn- test-page []
  (let [req {:headers {:accept "application/json"}
             :user {:id 1 :name "Ana" :email "ana@bakery.local" :role "admin" :password_hash "secret"}}
        r (resp/page req 422 "product-form" {:errors {:price "Preço inválido"}} #(throw (ex-info "HTML não deve ser renderizado" {})))
        data (json/parse (:body r))]
    (check "JSON mantém status de validação" 422 (:status r))
    (check "JSON entrega erros de campo" "Preço inválido" (get-in data [:data :errors :price]))
    (check "JSON não expõe credenciais do usuário" false (contains? (:user data) :password_hash))
    (check "resposta autenticada não fica em cache" "no-store" (get-in r [:headers :cache-control])))
  (let [r (resp/page {} 403 "forbidden" {} (fn [] "<h2>Acesso negado</h2>"))]
    (check "sem Accept JSON mantém HTML e status" [403 "<h2>Acesso negado</h2>"] [(:status r) (:body r)])
    (check "cache distingue HTML de JSON" "Accept" (get-in r [:headers :vary]))))

(defn run-tests
  "Executa os testes de bakery.http.response."
  []
  (test-set-cookie)
  (test-page))
