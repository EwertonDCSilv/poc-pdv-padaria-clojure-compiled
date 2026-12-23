;; padaria.http.cache-test — testes unitários de padaria.http.cache.
(ns padaria.http.cache-test
  (:require [clojure.string :as str]
            [padaria.http.cache :as cache]
            [padaria.util.json :as json]
            [padaria.teste :refer [verificar]]))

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

(defn- testar-cache-privado []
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
                                    {:status 200 :headers {:set-cookie "segredo"}}]))))

(defn testar
  "Executa os testes de padaria.http.cache."
  []
  (testar-cache-corpo)
  (testar-cache-privado))
