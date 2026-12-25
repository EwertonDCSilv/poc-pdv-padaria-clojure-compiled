;; bakery.http.routes-test — testes unitários de bakery.routes.
(ns bakery.http.routes-test
  (:require [bakery.http.routes :as routes]
            [bakery.test-support :refer [check]]))

(defn- test-url-login []
  (check "destino padrão não leva parâmetro" ["/login" "/login"]
             [(routes/url-login "/dashboard") (routes/url-login "/")])
  (check "outros destinos mantêm a barra legível" "/login?next=/products/1"
             (routes/url-login "/products/1"))
  (check "caracteres especiais continuam codificados" "/login?next=/products/p%C3%A3o%3Fx%26y"
             (routes/url-login "/products/pão?x&y")))

(defn run-tests
  "Executa os testes de bakery.routes."
  []
  (test-url-login))
