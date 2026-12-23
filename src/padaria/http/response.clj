;; padaria.http.response — construtores de resposta para o servidor nativo.
;;
;; Uma resposta é {:status int :headers {keyword string} :body string}; o
;; servidor nativo calcula content-length e decide a persistência HTTP/1.1.
(ns padaria.http.response
  (:require [clojure.string :as str]
            [padaria.util.json :as json]))

(defn html
  "Resposta HTML com `status` (200 por padrão)."
  ([body] (html 200 body))
  ([status body]
   {:status status
    :headers {:content-type "text/html; charset=utf-8"}
    :body body}))

(defn texto
  "Resposta text/plain."
  [status body]
  {:status status
   :headers {:content-type "text/plain; charset=utf-8"}
   :body body})

(defn pagina
  "As mesmas ações entregam dados ao React ou HTML para navegação sem JS."
  [req status tela dados render-html]
  (let [resposta (if (str/includes? (get-in req [:headers :accept] "") "application/json")
                   {:status status
                    :headers {:content-type "application/json; charset=utf-8"}
                    :body (json/escrever {:pagina tela
                                          :usuario (when (:usuario req)
                                                     (select-keys (:usuario req) [:id :nome :email :papel :loja :terminal :loja_atual]))
                                          :dados dados})}
                   (html status (render-html)))]
    (assoc resposta :headers (assoc (:headers resposta) :vary "Accept" :cache-control "no-store"))))

(defn redirecionar
  "303 See Other para `destino` (padrão Post/Redirect/Get)."
  [destino]
  {:status 303 :headers {:location destino} :body nil})

(defn com-cookie
  "Acrescenta Set-Cookie de sessão (HttpOnly, SameSite=Lax, Path=/) com
  validade de `max-age` segundos. Um só cookie por resposta: o servidor
  nativo modela headers como mapa."
  [resposta nome valor max-age]
  (assoc-in resposta [:headers :set-cookie]
            (str nome "=" valor "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" max-age)))

(defn apagar-cookie
  [resposta nome]
  (com-cookie resposta nome "" 0))
