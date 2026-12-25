;; bakery.http.response — construtores de resposta da API JSON.
;;
;; Uma resposta é {:status int :headers {keyword string} :body string}; o
;; servidor nativo calcula content-length e decide a persistência HTTP/1.1.
;; O servidor só fala JSON (e o CSV de vendas): telas, rótulos e navegação
;; ficam no frontend React.
(ns bakery.http.response
  (:require [bakery.util.json :as json]))

(defn json
  "Resposta JSON com `status` e o mapa `body`. Nunca vai a caches
  intermediários: as respostas de usuário logado são privadas."
  [status body]
  {:status status
   :headers {:content-type "application/json; charset=utf-8" :cache-control "no-store"}
   :body (json/write body)})

(defn ok
  "200 com `body`."
  [body]
  (json 200 body))

(defn created
  "201 com `body` (o recurso criado, ao menos com :id)."
  [body]
  (json 201 body))

(defn accepted
  "202: a ação foi enfileirada (outbox ou Kafka)."
  ([] (accepted {}))
  ([body] (json 202 body)))

(defn no-content
  "204 sem corpo."
  []
  {:status 204 :headers {:cache-control "no-store"} :body nil})

(defn error
  "Erro com o código estável `code` (para o frontend decidir) e a mensagem
  pt-BR `message`, que o frontend pode exibir."
  ([status code] (error status code nil))
  ([status code message]
   (json status (cond-> {:error code} message (assoc :message message)))))

(defn invalid
  "422 com os erros por campo: {:campo \"mensagem\"}."
  [errors]
  (json 422 {:error "validation" :errors errors}))

(defn not-found
  []
  (error 404 "not-found" "Registro não encontrado."))

(defn conflict
  "409: o estado mudou ou não permite a ação."
  [code message]
  (error 409 code message))

(defn text
  "Resposta text/plain (health e métricas)."
  [status body]
  {:status status
   :headers {:content-type "text/plain; charset=utf-8"}
   :body body})

(defn with-cookie
  "Acrescenta Set-Cookie de sessão (HttpOnly, SameSite=Lax, Path=/) com
  validade de `max-age` segundos."
  [response name value max-age]
  (assoc-in response [:headers :set-cookie]
            (str name "=" value "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" max-age)))

(defn delete-cookie
  [response name]
  (with-cookie response name "" 0))
