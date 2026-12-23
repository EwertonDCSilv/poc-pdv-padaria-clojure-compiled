;; bakery.http.response — construtores de resposta para o servidor nativo.
;;
;; Uma resposta é {:status int :headers {keyword string} :body string}; o
;; servidor nativo calcula content-length e decide a persistência HTTP/1.1.
(ns bakery.http.response
  (:require [clojure.string :as str]
            [bakery.util.json :as json]))

(defn html
  "Resposta HTML com `status` (200 por padrão)."
  ([body] (html 200 body))
  ([status body]
   {:status status
    :headers {:content-type "text/html; charset=utf-8"}
    :body body}))

(defn text
  "Resposta text/plain."
  [status body]
  {:status status
   :headers {:content-type "text/plain; charset=utf-8"}
   :body body})

(defn page
  "As mesmas ações entregam dados ao React ou HTML para navegação sem JS."
  [req status screen data render-html]
  (let [response (if (str/includes? (get-in req [:headers :accept] "") "application/json")
                   {:status status
                    :headers {:content-type "application/json; charset=utf-8"}
                    :body (json/write {:page screen
                                          :user (when (:user req)
                                                     (select-keys (:user req) [:id :name :email :role :store :terminal :current_store]))
                                          :data data})}
                   (html status (render-html)))]
    (assoc response :headers (assoc (:headers response) :vary "Accept" :cache-control "no-store"))))

(defn redirect
  "303 See Other para `destination` (padrão Post/Redirect/Get)."
  [destination]
  {:status 303 :headers {:location destination} :body nil})

(defn with-cookie
  "Acrescenta Set-Cookie de sessão (HttpOnly, SameSite=Lax, Path=/) com
  validade de `max-age` segundos. Um só cookie por resposta: o servidor
  nativo modela headers como mapa."
  [response name value max-age]
  (assoc-in response [:headers :set-cookie]
            (str name "=" value "; Path=/; HttpOnly; SameSite=Lax; Max-Age=" max-age)))

(defn delete-cookie
  [response name]
  (with-cookie response name "" 0))
