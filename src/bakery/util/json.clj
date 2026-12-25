;; bakery.util.json — adaptador JSON sobre Jackson (papel do cheshire no Clojure/JVM).
;;
;; A escrita monta a árvore Jackson com JsonNodeFactory. A leitura em
;; streaming preserva a precisão decimal sem passar por double.
;; Números com fração viram strings decimais exatas ("4.50"): o runtime nativo
;; não tem BigDecimal e double perderia centavos.
(ns bakery.util.json
  (:import (com.fasterxml.jackson.core JsonFactory)
           (com.fasterxml.jackson.databind ObjectMapper)
           (com.fasterxml.jackson.databind.node JsonNodeFactory)
           (java.math BigDecimal)))

(def ^:private factory (atom nil))
(def ^:private mapper (atom nil))

(defn- json-factory []
  (or @factory (reset! factory (JsonFactory.))))

(defn- object-mapper []
  (or @mapper (reset! mapper (ObjectMapper.))))

;; ---------------------------------------------------------------- leitura

(declare parse-value)

(defn- token
  "Nome do próximo token do parser `p` (\"START_OBJECT\", ...), ou nil no fim."
  [p]
  (when-let [t (.nextToken p)]
    (.name t)))

(defn- parse-object
  [p]
  (loop [m {}]
    (let [t (token p)]
      (if (= t "END_OBJECT")
        m
        (let [k (.currentName p)]
          (recur (assoc m (keyword k) (parse-value p (token p)))))))))

(defn- parse-array
  [p]
  (loop [v []]
    (let [t (token p)]
      (if (= t "END_ARRAY")
        v
        (recur (conj v (parse-value p t)))))))

(defn- parse-value
  "Valor Clojure do token `t` já consumido em `p`."
  [p t]
  (case t
    "START_OBJECT" (parse-object p)
    "START_ARRAY" (parse-array p)
    "VALUE_STRING" (.getText p)
    "VALUE_NUMBER_INT" (.getLongValue p)
    "VALUE_NUMBER_FLOAT" (.toPlainString (.getDecimalValue p))
    "VALUE_TRUE" true
    "VALUE_FALSE" false
    "VALUE_NULL" nil
    (throw (ex-info "JSON inválido" {:kind :invalid-json :token t}))))

(defn parse
  "Converte o texto JSON `s` em dados Clojure: objetos -> mapas com chaves
  keyword, arrays -> vetores, inteiros -> long, frações -> string decimal.
  Lança a exceção do Jackson (JsonProcessingException) para JSON malformado."
  [s]
  (with-open [p (.createParser (json-factory) s)]
    (parse-value p (token p))))

;; ---------------------------------------------------------------- escrita

(declare node)

(defn- in-object
  [f m]
  (let [o (.objectNode f)]
    (doseq [[k v] m]
      (.set o (name k) (node f v)))
    o))

(defn- no-array
  [f xs]
  (let [a (.arrayNode f)]
    (doseq [x xs]
      (.add a (node f x)))
    a))

(defn- node
  "JsonNode equivalente ao valor Clojure `x`. BigDecimal (handle) vira número.
  O handle é reconhecido por `class`: no compilador 82c07e0,
  `(instance? BigDecimal x)` devolve false (LIMITATIONS.md, seção Interop)."
  [f x]
  (cond
    (nil? x) (.nullNode f)
    (map? x) (in-object f x)
    (or (vector? x) (seq? x)) (no-array f x)
    (string? x) (.textNode f x)
    (keyword? x) (.textNode f (name x))
    (boolean? x) (.booleanNode f x)
    (integer? x) (.numberNode f x)
    (number? x) (.numberNode f x)
    (= BigDecimal (class x)) (.numberNode f x)
    :else (.textNode f (str x))))

(defn decimal
  "Marca a string decimal `s` (\"4.50\") para ser escrita como número JSON."
  [s]
  (BigDecimal. (str s)))

(defn write
  "Texto JSON compacto do valor Clojure `x`."
  [x]
  (.writeValueAsString (object-mapper) (node JsonNodeFactory/instance x)))
