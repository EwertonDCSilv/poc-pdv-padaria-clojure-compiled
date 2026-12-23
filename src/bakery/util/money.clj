;; bakery.util.money — aritmética monetária exata com java.math.BigDecimal.
;;
;; O runtime nativo não tem BigDecimal e double perderia centavos, então os
;; valores circulam como strings decimais com ponto e duas casas ("4.50") e
;; viram BigDecimal (handle Java) só dentro destas funções. Todas devolvem
;; strings, prontas para o JSON, o SQL (CAST(? AS numeric)) e o CSV.
(ns bakery.util.money
  (:require [clojure.string :as str])
  (:import (java.math BigDecimal RoundingMode)))

(def zero "0.00")

(defn- bd
  "BigDecimal de escala 2 a partir de string decimal ou inteiro."
  [v]
  (.setScale (BigDecimal. (str v)) 2 RoundingMode/HALF_UP))

(defn- text [b] (.toPlainString b))

(defn valid?
  "Verdadeiro para um valor digitado como 4,50 / 4.5 / 1234 (até 8 dígitos
  inteiros e 2 casas)."
  [s]
  (boolean (re-matches #"\d{1,8}([.,]\d{1,2})?" (str/trim (str s)))))

(defn normalize
  "\"4,5\" -> \"4.50\"; nil quando `s` não é um valor válido."
  [s]
  (when (valid? s)
    (text (bd (str/replace (str/trim (str s)) "," ".")))))

(defn add
  "Soma de valores decimais."
  [& values]
  (text (reduce (fn [acc v] (.add acc (bd v))) (bd 0) values)))

(defn subtract
  [a b]
  (text (.subtract (bd a) (bd b))))

(defn multiply
  "Valor × quantidade inteira."
  [value quantity]
  (text (.multiply (bd value) (BigDecimal/valueOf quantity))))

(defn compare
  "-1, 0 ou 1, como compareTo."
  [a b]
  (.compareTo (bd a) (bd b)))

(defn positive? [v] (pos? (compare v 0)))

(defn divide
  "Valor ÷ n com arredondamento HALF_UP (ticket médio). n zero dá \"0.00\"."
  [value n]
  (if (zero? n)
    zero
    (text (.divide (bd value) (BigDecimal/valueOf n) 2 RoundingMode/HALF_UP))))

(defn apply-percent
  "`pct`% de `value` (pct inteiro ou com uma casa, \"12,5\"), HALF_UP."
  [value pct]
  (text (.setScale (.divide (.multiply (bd value) (BigDecimal. (str/replace (str pct) "," ".")))
                             (BigDecimal/valueOf 100))
                    2 RoundingMode/HALF_UP)))

(defn percent
  "Participação de `part` em `all`, em %, com uma casa (\"42.5\")."
  [part all]
  (if (zero? (compare all 0))
    "0.0"
    (.toPlainString (.divide (.multiply (bd part) (BigDecimal/valueOf 100)) (bd all) 1 RoundingMode/HALF_UP))))

(defn decimal-br
  "\"1234.50\" -> \"1234,50\" (CSV para planilhas pt-BR)."
  [v]
  (str/replace (text (bd v)) "." ","))

(defn to-form
  "\"4.50\" -> \"4,50\" para reexibir num campo."
  [v]
  (if (str/blank? (str v)) "" (decimal-br v)))
