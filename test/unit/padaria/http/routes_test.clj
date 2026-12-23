;; padaria.http.routes-test — testes unitários de padaria.routes.
(ns padaria.http.routes-test
  (:require [padaria.http.routes :as routes]
            [padaria.teste :refer [verificar]]))

(defn- testar-url-login []
  (verificar "destino padrão não leva parâmetro" ["/login" "/login"]
             [(routes/url-login "/painel") (routes/url-login "/")])
  (verificar "outros destinos mantêm a barra legível" "/login?proximo=/produtos/1"
             (routes/url-login "/produtos/1"))
  (verificar "caracteres especiais continuam codificados" "/login?proximo=/produtos/p%C3%A3o%3Fx%26y"
             (routes/url-login "/produtos/pão?x&y")))

(defn testar
  "Executa os testes de padaria.routes."
  []
  (testar-url-login))
