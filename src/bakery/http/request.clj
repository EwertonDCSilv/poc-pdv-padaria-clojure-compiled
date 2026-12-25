;; bakery.http.request — enriquecimento da requisição do servidor nativo.
;;
;; O servidor nativo entrega {:method :path :headers :body}, com a query string
;; ainda dentro de :path. Aqui separamos caminho e query e decodificamos
;; formulários application/x-www-form-urlencoded. Funções puras.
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
  "[caminho query] de um alvo de requisição como \"/produtos?q=pao\"."
  [target]
  (if-let [i (str/index-of target "?")]
    [(subs target 0 i) (subs target (inc i))]
    [target ""]))

(defn- form?
  [req]
  (str/starts-with? (str (get-in req [:headers :content-type]))
                    "application/x-www-form-urlencoded"))

(defn- json-body [req]
  (try
    (let [body (json/parse (:body req))]
      (if (and (map? body) (every? string? (vals body))) body ::invalid))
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

(defn enrich
  "Acrescenta :uri (caminho sem query), :query, :form e :cookies à requisição
  nativa."
  [req]
  (let [[uri query] (split-path (:path req))
        body (cond
                (and (= :post (:method req))
                     (str/starts-with? (str (get-in req [:headers :content-type])) "application/json"))
                (json-body req)
                (form? req) (parse-params (:body req))
                :else {})]
    (assoc req
           :uri uri
           :query (parse-params query)
           :form body
           :invalid-json? (= ::invalid body)
           :cookies (parse-cookies (get-in req [:headers :cookie])))))
