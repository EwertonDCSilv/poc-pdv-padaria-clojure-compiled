;; padaria.http.request — enriquecimento da requisição do servidor nativo.
;;
;; O servidor nativo entrega {:method :path :headers :body}, com a query string
;; ainda dentro de :path. Aqui separamos caminho e query e decodificamos
;; formulários application/x-www-form-urlencoded. Funções puras.
(ns padaria.http.request
  (:require [clojure.string :as str]
            [padaria.util.json :as json])
  (:import (java.net URLDecoder)))

(defn- decodificar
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
                  (assoc acc (keyword (decodificar k)) (decodificar (or v ""))))))
            {}
            (str/split s #"&"))))

(defn separar-caminho
  "[caminho query] de um alvo de requisição como \"/produtos?q=pao\"."
  [alvo]
  (if-let [i (str/index-of alvo "?")]
    [(subs alvo 0 i) (subs alvo (inc i))]
    [alvo ""]))

(defn- formulario?
  [req]
  (str/starts-with? (str (get-in req [:headers :content-type]))
                    "application/x-www-form-urlencoded"))

(defn- corpo-json [req]
  (try
    (let [corpo (json/ler (:body req))]
      (if (and (map? corpo) (every? string? (vals corpo))) corpo ::invalido))
    (catch Exception _ ::invalido)))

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

(defn enriquecer
  "Acrescenta :uri (caminho sem query), :query, :form e :cookies à requisição
  nativa."
  [req]
  (let [[uri query] (separar-caminho (:path req))
        corpo (cond
                (and (= :post (:method req))
                     (str/starts-with? (str (get-in req [:headers :content-type])) "application/json"))
                (corpo-json req)
                (formulario? req) (parse-params (:body req))
                :else {})]
    (assoc req
           :uri uri
           :query (parse-params query)
           :form corpo
           :json-invalido? (= ::invalido corpo)
           :cookies (parse-cookies (get-in req [:headers :cookie])))))
