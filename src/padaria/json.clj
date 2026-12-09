;; padaria.json — adaptador JSON sobre Jackson (papel do cheshire no Clojure/JVM).
;;
;; Limites da ponte que moldam este código (ver LIMITACOES.md):
;; - coleções nativas não atravessam para o Java, então não dá para chamar
;;   ObjectMapper.writeValueAsString com um mapa Clojure: a árvore é montada
;;   nó a nó com JsonNodeFactory;
;; - o iterador de ObjectNode.fieldNames() (LinkedHashMap) lança
;;   IllegalAccessException na ponte, então a leitura usa o JsonParser de
;;   streaming, que só expõe classes públicas;
;; - `=` entre handles de enum compara a referência, então os tokens são
;;   comparados pelo nome (.name).
;; Números com fração viram strings decimais exatas ("4.50"): o runtime nativo
;; não tem BigDecimal e double perderia centavos.
(ns padaria.json
  (:import (com.fasterxml.jackson.core JsonFactory)
           (com.fasterxml.jackson.databind ObjectMapper)
           (com.fasterxml.jackson.databind.node JsonNodeFactory)
           (java.math BigDecimal)))

(def ^:private fabrica (atom nil))
(def ^:private mapper (atom nil))

(defn- json-factory []
  (or @fabrica (reset! fabrica (JsonFactory.))))

(defn- object-mapper []
  (or @mapper (reset! mapper (ObjectMapper.))))

;; ---------------------------------------------------------------- leitura

(declare ler-valor)

(defn- token
  "Nome do próximo token do parser `p` (\"START_OBJECT\", ...), ou nil no fim."
  [p]
  (when-let [t (.nextToken p)]
    (.name t)))

(defn- ler-objeto
  [p]
  (loop [m {}]
    (let [t (token p)]
      (if (= t "END_OBJECT")
        m
        (let [k (.currentName p)]
          (recur (assoc m (keyword k) (ler-valor p (token p)))))))))

(defn- ler-array
  [p]
  (loop [v []]
    (let [t (token p)]
      (if (= t "END_ARRAY")
        v
        (recur (conj v (ler-valor p t)))))))

(defn- ler-valor
  "Valor Clojure do token `t` já consumido em `p`."
  [p t]
  (case t
    "START_OBJECT" (ler-objeto p)
    "START_ARRAY" (ler-array p)
    "VALUE_STRING" (.getText p)
    "VALUE_NUMBER_INT" (.getLongValue p)
    "VALUE_NUMBER_FLOAT" (.toPlainString (.getDecimalValue p))
    "VALUE_TRUE" true
    "VALUE_FALSE" false
    "VALUE_NULL" nil
    (throw (ex-info "JSON inválido" {:kind :json-invalido :token t}))))

(defn ler
  "Converte o texto JSON `s` em dados Clojure: objetos -> mapas com chaves
  keyword, arrays -> vetores, inteiros -> long, frações -> string decimal.
  Lança a exceção do Jackson (JsonProcessingException) para JSON malformado."
  [s]
  (let [p (.createParser (json-factory) s)]
    (try
      (ler-valor p (token p))
      (finally (.close p)))))

;; ---------------------------------------------------------------- escrita

(declare no)

(defn- no-objeto
  [f m]
  (let [o (.objectNode f)]
    (doseq [[k v] m]
      (.set o (name k) (no f v)))
    o))

(defn- no-array
  [f xs]
  (let [a (.arrayNode f)]
    (doseq [x xs]
      (.add a (no f x)))
    a))

(defn- no
  "JsonNode equivalente ao valor Clojure `x`. BigDecimal (handle) vira número."
  [f x]
  (cond
    (nil? x) (.nullNode f)
    (map? x) (no-objeto f x)
    (or (vector? x) (seq? x)) (no-array f x)
    (string? x) (.textNode f x)
    (keyword? x) (.textNode f (name x))
    (boolean? x) (.booleanNode f x)
    (integer? x) (.numberNode f x)
    (instance? BigDecimal x) (.numberNode f x)
    (number? x) (.numberNode f x)
    :else (.textNode f (str x))))

(defn decimal
  "Marca a string decimal `s` (\"4.50\") para ser escrita como número JSON."
  [s]
  (BigDecimal. (str s)))

(defn escrever
  "Texto JSON compacto do valor Clojure `x`."
  [x]
  (.writeValueAsString (object-mapper) (no JsonNodeFactory/instance x)))
