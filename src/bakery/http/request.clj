;; bakery.http.request — enriquecimento da requisição do servidor nativo.
;;
;; O servidor nativo entrega {:method :path :headers :body}, com a query string
;; ainda dentro de :path. Aqui separamos caminho e query e lemos o corpo JSON
;; das requisições que mudam estado. Funções puras.
;;
;; O corpo vira :input, um mapa keyword->string: os models validam texto, como
;; o que chega de um campo de formulário. Números e booleanos JSON viram texto
;; ("3", "true"); null some. Um campo pode ser uma lista de objetos com valores
;; simples (os itens da venda), normalizados do mesmo jeito.
(ns bakery.http.request
  (:require [clojure.string :as str]
            [bakery.util.json :as json])
  (:import (java.net URLDecoder)))

(defn- decode
  "Decodifica um componente urlencoded em UTF-8 (\"+\" vira espaço)."
  [s]
  (URLDecoder/decode s "UTF-8"))

(defn parse-params
  "Mapa keyword->string de uma string `a=1&b=2`. Chaves repetidas: vence a
  última. Pares sem nome são ignorados."
  [s]
  (if (str/blank? s)
    {}
    (reduce (fn [acc par]
              (let [[k v] (str/split par #"=" 2)]
                (if (str/blank? k)
                  acc
                  (assoc acc (keyword (decode k)) (decode (or v ""))))))
            {}
            (str/split s #"&"))))

(defn split-path
  "[caminho query] de um alvo de requisição como \"/products?q=pao\"."
  [target]
  (if-let [i (str/index-of target "?")]
    [(subs target 0 i) (subs target (inc i))]
    [target ""]))

(defn- scalar?
  [v]
  (or (string? v) (number? v) (true? v) (false? v)))

(defn- scalars
  "Mapa sem nulls e com os valores simples como texto, ou ::invalid se algum
  valor não for simples."
  [m]
  (reduce-kv (fn [acc k v]
               (cond
                 (nil? v) acc
                 (scalar? v) (assoc acc k (str v))
                 :else (reduced ::invalid)))
             {} m))

(defn- field
  "Valor de um campo do corpo: texto, ou lista de objetos simples."
  [v]
  (cond
    (nil? v) nil
    (scalar? v) (str v)
    (and (vector? v) (every? map? v)) (let [xs (mapv scalars v)]
                                         (if (some #(= ::invalid %) xs) ::invalid xs))
    :else ::invalid))

(defn json-input
  "Corpo JSON como :input; ::invalid quando não é um objeto de campos simples
  (ou de listas de objetos simples)."
  [body]
  (try
    (let [m (if (str/blank? body) {} (json/parse body))]
      (if (map? m)
        (reduce-kv (fn [acc k v]
                     (let [f (field v)]
                       (cond
                         (nil? f) acc
                         (= ::invalid f) (reduced ::invalid)
                         :else (assoc acc k f))))
                   {} m)
        ::invalid))
    (catch Exception _ ::invalid)))

(defn parse-cookies
  "Mapa nome->valor do header Cookie (\"a=1; b=2\"). Valores não são
  decodificados."
  [header]
  (if (str/blank? header)
    {}
    (reduce (fn [acc par]
              (let [[k v] (str/split (str/trim par) #"=" 2)]
                (if (str/blank? k) acc (assoc acc k (or v "")))))
            {}
            (str/split header #";"))))

(def ^:private with-body #{:post :put :patch :delete})

(defn enrich
  "Acrescenta :uri (caminho sem query), :query, :input, :invalid-json? e
  :cookies à requisição nativa. Só POST, PUT, PATCH e DELETE leem corpo."
  [req]
  (let [[uri query] (split-path (:path req))
        input (if (contains? with-body (:method req)) (json-input (:body req)) {})]
    (assoc req
           :uri uri
           :query (parse-params query)
           :input (if (= ::invalid input) {} input)
           :invalid-json? (= ::invalid input)
           :cookies (parse-cookies (get-in req [:headers :cookie])))))
