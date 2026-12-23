;; bakery.http.router-test — testes unitários de bakery.http.router.
(ns bakery.http.router-test
  (:require [bakery.http.router :as router]
            [bakery.test-support :refer [check]]))

(defn- test-router []
  (check "segmentos ignoram barras extras" ["products" "3"] (router/segments "/products/3/"))
  (check "raiz não tem segmentos" [] (router/segments "/"))
  (check "captura de :id" {:id "42"} (router/match ["products" :id "edit"] ["products" "42" "edit"]))
  (check "literal divergente não casa" nil (router/match ["products" :id "edit"] ["products" "42" "x"]))
  (check "tamanho divergente não casa" nil (router/match ["products"] ["products" "1"]))
  (let [routes [[:get ["products" "new"] :new :logged]
               [:get ["products" :id] :show :logged]
               [:post ["products" :id "delete"] :delete :admin]
               [:post ["products" :id] :update]]]
    (check "literal vence captura pela ordem" :new (:handler (router/route routes :get "/products/new")))
    (check "rota devolve o nível de acesso e o padrão" {:handler :delete :params {:id "7"} :access :admin
                                                            :default ["products" :id "delete"]}
               (router/route routes :post "/products/7/delete"))
    (check "padrão vira rótulo de métrica" "/products/:id/delete"
               (router/label ["products" :id "delete"]))
    (check "rota sem acesso declarado devolve nil" [:update nil]
               ((juxt :handler :access) (router/route routes :post "/products/7")))
    (check "rota inexistente" nil (router/route routes :delete "/products/7"))))

(defn run-tests
  "Executa os testes de bakery.http.router."
  []
  (test-router))
