;; padaria.http-test — roteador, requisição, cookies e respostas.
(ns padaria.http-test
  (:require [clojure.string :as str]
            [padaria.http.request :as request]
            [padaria.http.cache :as cache]
            [padaria.http.response :as resp]
            [padaria.http.router :as router]
            [padaria.json :as json]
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
             (get-in (request/enriquecer {:method :get :path "/" :headers {:cookie "s=t"}}) [:cookies "s"]))
  (verificar "Set-Cookie com atributos de segurança"
             "s=v; Path=/; HttpOnly; SameSite=Lax; Max-Age=60"
             (get-in (resp/com-cookie (resp/redirecionar "/") "s" "v" 60) [:headers :set-cookie]))
  (verificar "apagar cookie usa Max-Age=0" true
             (boolean (re-find #"^s=; .*Max-Age=0$"
                               (get-in (resp/apagar-cookie (resp/redirecionar "/") "s") [:headers :set-cookie])))))

(defn- testar-cache-corpo []
  (let [resposta {:status 200 :headers {:content-type "text/html" :x-teste "João"}
                  :body ""}
        corpo (str "\n{\"ação\":\"🥐\"}\n\u0000" (apply str (repeat 70000 "x")))]
    (verificar "codec preserva corpo vazio e metadados Unicode" resposta
               (cache/decodificar (cache/codificar resposta)))
    (let [resposta (assoc resposta :body corpo)
          entrada (cache/codificar resposta)]
      (verificar "codec preserva corpo opaco grande com Unicode, quebra de linha e NUL"
                 resposta (cache/decodificar entrada))
      (verificar "entrada guarda o corpo sem escapes JSON" true (str/ends-with? entrada corpo))
      (verificar "codec recusa formato antigo, truncamento e cookie"
                 [:invalido :invalido :invalido]
                 (mapv #(try (cache/decodificar %) (catch Exception _ :invalido))
                       [(json/escrever resposta)
                        (subs entrada 0 (dec (count entrada)))
                        (cache/codificar (assoc-in resposta [:headers :Set-Cookie] "sessao=x"))])))))

(defn testar
  "Executa os casos da camada HTTP."
  []
  (testar-roteador)
  (testar-requisicao)
  (testar-cookies)
  (testar-cache-corpo)
  (let [req {:method :get :uri "/produtos" :query {:q "pão"}
             :headers {:accept "application/json"}
             :usuario {:id 1 :papel "admin" :terminal_id 2}}
        k (cache/identidade req)]
    (verificar "cache privado só permite GET autenticado da lista explícita" [true false false false]
               [(cache/elegivel? req) (cache/elegivel? (assoc req :method :post))
                (cache/elegivel? (dissoc req :usuario)) (cache/elegivel? (assoc req :uri "/conta"))])
    (verificar "cache separa usuário, papel, terminal, filtros e HTML/JSON" [false false false false false]
               (mapv #(= k (cache/identidade %))
                     [(assoc-in req [:usuario :id] 9) (assoc-in req [:usuario :papel] "atendente")
                      (assoc-in req [:usuario :terminal_id] 8) (assoc req :query {:q "café"})
                      (assoc req :headers {:accept "text/html"})]))
    (verificar "cache recusa erro, redirecionamento e cookie" [true false false false]
               (mapv cache/guardar? [{:status 200} {:status 403} {:status 303}
                                    {:status 200 :headers {:set-cookie "segredo"}}])))
  (let [req {:headers {:accept "application/json"}
             :usuario {:id 1 :nome "Ana" :email "ana@padaria.local" :papel "admin" :senha_hash "secreto"}}
        r (resp/pagina req 422 "produto-form" {:erros {:preco "Preço inválido"}} #(throw (ex-info "HTML não deve ser renderizado" {})))
        dados (json/ler (:body r))]
    (verificar "JSON mantém status de validação" 422 (:status r))
    (verificar "JSON entrega erros de campo" "Preço inválido" (get-in dados [:dados :erros :preco]))
    (verificar "JSON não expõe credenciais do usuário" false (contains? (:usuario dados) :senha_hash))
    (verificar "resposta autenticada não fica em cache" "no-store" (get-in r [:headers :cache-control])))
  (let [r (resp/pagina {} 403 "proibido" {} (fn [] "<h2>Acesso negado</h2>"))]
    (verificar "sem Accept JSON mantém HTML e status" [403 "<h2>Acesso negado</h2>"] [(:status r) (:body r)])
    (verificar "cache distingue HTML de JSON" "Accept" (get-in r [:headers :vary]))))
