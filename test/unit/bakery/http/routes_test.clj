;; bakery.http.routes-test — testes unitários de bakery.http.routes.
(ns bakery.http.routes-test
  (:require [bakery.controller.products :as products]
            [bakery.http.router :as router]
            [bakery.http.routes :as routes]
            [bakery.test-support :refer [check]]))

(defn- test-api-path []
  (check "a API fica sob /api" ["/products" "/products/1" "/"]
             [(routes/api-path "/api/products") (routes/api-path "/api/products/1") (routes/api-path "/api")])
  (check "operação fica fora de /api" ["/health" "/ready" "/metrics"]
             (mapv routes/api-path ["/health" "/ready" "/metrics"]))
  (check "o servidor não serve telas nem arquivos" [nil nil nil nil]
             (mapv routes/api-path ["/" "/products" "/assets/app.js" "/apifoo"])))

(defn- test-table []
  (let [handler #(:handler (router/route routes/routes %1 %2))]
    (check "um recurso, um método por ação" [true true true true]
           [(= products/show (handler :get "/products/3")) (= products/update (handler :put "/products/3"))
            (= products/delete (handler :delete "/products/3")) (= products/move (handler :post "/products/3/movements"))])
    (check "nenhuma rota de tela (edit, delete por POST)" [nil nil]
           [(handler :get "/products/3/edit") (handler :post "/products/3/delete")]))
  (check "excluir produto e administrar usuários exigem admin" [:admin :admin :logged]
         [(:access (router/route routes/routes :delete "/products/3"))
          (:access (router/route routes/routes :get "/users"))
          (:access (router/route routes/routes :put "/products/3"))]))

(defn run-tests
  "Executa os testes de bakery.http.routes."
  []
  (test-api-path)
  (test-table))
