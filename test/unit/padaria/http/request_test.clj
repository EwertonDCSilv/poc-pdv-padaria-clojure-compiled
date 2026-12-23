;; padaria.http.request-test — testes unitários de padaria.http.request.
(ns padaria.http.request-test
  (:require [padaria.http.request :as request]
            [padaria.teste :refer [verificar]]))

(defn- testar-requisicao []
  (verificar "query string decodificada" {:q "pão doce" :msg "criado"}
             (request/parse-params "q=p%C3%A3o+doce&msg=criado"))
  (verificar "pares sem nome são ignorados e valor vazio é aceito" {:a ""}
             (request/parse-params "=x&a="))
  (verificar "separa caminho e query" ["/produtos" "q=1"] (request/separar-caminho "/produtos?q=1"))
  (verificar "requisição enriquecida com formulário"
             {:uri "/produtos" :query {} :form {:nome "Bolo & cia"}}
             (select-keys (request/enriquecer {:method :post :path "/produtos"
                                               :headers {:content-type "application/x-www-form-urlencoded"}
                                               :body "nome=Bolo+%26+cia"})
                          [:uri :query :form]))
  (verificar "corpo sem content-type de formulário é ignorado" {}
             (:form (request/enriquecer {:method :post :path "/x" :headers {} :body "a=1"}))))

(defn- testar-cookies []
  (verificar "cookies separados por ponto e vírgula" {"a" "1" "padaria_sessao" "abc=="}
             (request/parse-cookies "a=1;  padaria_sessao=abc=="))
  (verificar "header ausente" {} (request/parse-cookies nil))
  (verificar "cookie chega em :cookies" "t"
             (get-in (request/enriquecer {:method :get :path "/" :headers {:cookie "s=t"}}) [:cookies "s"])))

(defn testar
  "Executa os testes de padaria.http.request."
  []
  (testar-requisicao)
  (testar-cookies))
