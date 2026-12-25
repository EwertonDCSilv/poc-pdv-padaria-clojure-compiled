;; bakery.http.response-test — testes unitários de bakery.http.response.
(ns bakery.http.response-test
  (:require [bakery.http.response :as resp]
            [bakery.util.json :as json]
            [bakery.test-support :refer [check]]))

(defn- test-set-cookie []
  (check "Set-Cookie com atributos de segurança"
             "s=v; Path=/; HttpOnly; SameSite=Lax; Max-Age=60"
             (get-in (resp/with-cookie (resp/no-content) "s" "v" 60) [:headers :set-cookie]))
  (check "apagar cookie usa Max-Age=0" true
             (boolean (re-find #"^s=; .*Max-Age=0$"
                               (get-in (resp/delete-cookie (resp/no-content) "s") [:headers :set-cookie])))))

(defn- test-json []
  (let [r (resp/invalid {:price "Preço inválido"})
        body (json/parse (:body r))]
    (check "422 com erros por campo" [422 "validation" "Preço inválido"]
           [(:status r) (:error body) (get-in body [:errors :price])])
    (check "JSON nunca vai a caches intermediários" "no-store" (get-in r [:headers :cache-control]))
    (check "content-type JSON" "application/json; charset=utf-8" (get-in r [:headers :content-type])))
  (check "erro com código estável e mensagem" {:error "conflict" :message "mudou"}
         (json/parse (:body (resp/conflict "conflict" "mudou"))))
  (check "erro sem mensagem só traz o código" {:error "csrf"}
         (json/parse (:body (resp/error 403 "csrf"))))
  (check "201 e 204" [201 204 nil] [(:status (resp/created {:id 1})) (:status (resp/no-content)) (:body (resp/no-content))]))

(defn run-tests
  "Executa os testes de bakery.http.response."
  []
  (test-set-cookie)
  (test-json))
