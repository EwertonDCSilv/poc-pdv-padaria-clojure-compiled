;; padaria.http.response-test — testes unitários de padaria.http.response.
(ns padaria.http.response-test
  (:require [padaria.http.response :as resp]
            [padaria.util.json :as json]
            [padaria.teste :refer [verificar]]))

(defn- testar-set-cookie []
  (verificar "Set-Cookie com atributos de segurança"
             "s=v; Path=/; HttpOnly; SameSite=Lax; Max-Age=60"
             (get-in (resp/com-cookie (resp/redirecionar "/") "s" "v" 60) [:headers :set-cookie]))
  (verificar "apagar cookie usa Max-Age=0" true
             (boolean (re-find #"^s=; .*Max-Age=0$"
                               (get-in (resp/apagar-cookie (resp/redirecionar "/") "s") [:headers :set-cookie])))))

(defn- testar-pagina []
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

(defn testar
  "Executa os testes de padaria.http.response."
  []
  (testar-set-cookie)
  (testar-pagina))
