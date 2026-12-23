;; padaria.http.router-test — testes unitários de padaria.http.router.
(ns padaria.http.router-test
  (:require [padaria.http.router :as router]
            [padaria.teste :refer [verificar]]))

(defn- testar-roteador []
  (verificar "segmentos ignoram barras extras" ["produtos" "3"] (router/segmentos "/produtos/3/"))
  (verificar "raiz não tem segmentos" [] (router/segmentos "/"))
  (verificar "captura de :id" {:id "42"} (router/casar ["produtos" :id "editar"] ["produtos" "42" "editar"]))
  (verificar "literal divergente não casa" nil (router/casar ["produtos" :id "editar"] ["produtos" "42" "x"]))
  (verificar "tamanho divergente não casa" nil (router/casar ["produtos"] ["produtos" "1"]))
  (let [rotas [[:get ["produtos" "novo"] :novo :logado]
               [:get ["produtos" :id] :mostrar :logado]
               [:post ["produtos" :id "excluir"] :excluir :admin]
               [:post ["produtos" :id] :atualizar]]]
    (verificar "literal vence captura pela ordem" :novo (:handler (router/rotear rotas :get "/produtos/novo")))
    (verificar "rota devolve o nível de acesso e o padrão" {:handler :excluir :params {:id "7"} :acesso :admin
                                                            :padrao ["produtos" :id "excluir"]}
               (router/rotear rotas :post "/produtos/7/excluir"))
    (verificar "padrão vira rótulo de métrica" "/produtos/:id/excluir"
               (router/rotulo ["produtos" :id "excluir"]))
    (verificar "rota sem acesso declarado devolve nil" [:atualizar nil]
               ((juxt :handler :acesso) (router/rotear rotas :post "/produtos/7")))
    (verificar "rota inexistente" nil (router/rotear rotas :delete "/produtos/7"))))

(defn testar
  "Executa os testes de padaria.http.router."
  []
  (testar-roteador))
