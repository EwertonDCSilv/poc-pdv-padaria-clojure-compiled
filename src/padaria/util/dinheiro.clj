;; padaria.util.dinheiro — aritmética monetária exata com java.math.BigDecimal.
;;
;; O runtime nativo não tem BigDecimal e double perderia centavos, então os
;; valores circulam como strings decimais com ponto e duas casas ("4.50") e
;; viram BigDecimal (handle Java) só dentro destas funções. Todas devolvem
;; strings, prontas para o JSON, o SQL (CAST(? AS numeric)) e o CSV.
(ns padaria.util.dinheiro
  (:require [clojure.string :as str])
  (:import (java.math BigDecimal RoundingMode)))

(def zero "0.00")

(defn- bd
  "BigDecimal de escala 2 a partir de string decimal ou inteiro."
  [v]
  (.setScale (BigDecimal. (str v)) 2 RoundingMode/HALF_UP))

(defn- texto [b] (.toPlainString b))

(defn valido?
  "Verdadeiro para um valor digitado como 4,50 / 4.5 / 1234 (até 8 dígitos
  inteiros e 2 casas)."
  [s]
  (boolean (re-matches #"\d{1,8}([.,]\d{1,2})?" (str/trim (str s)))))

(defn normalizar
  "\"4,5\" -> \"4.50\"; nil quando `s` não é um valor válido."
  [s]
  (when (valido? s)
    (texto (bd (str/replace (str/trim (str s)) "," ".")))))

(defn somar
  "Soma de valores decimais."
  [& valores]
  (texto (reduce (fn [acc v] (.add acc (bd v))) (bd 0) valores)))

(defn subtrair
  [a b]
  (texto (.subtract (bd a) (bd b))))

(defn multiplicar
  "Valor × quantidade inteira."
  [valor quantidade]
  (texto (.multiply (bd valor) (BigDecimal/valueOf quantidade))))

(defn comparar
  "-1, 0 ou 1, como compareTo."
  [a b]
  (.compareTo (bd a) (bd b)))

(defn positivo? [v] (pos? (comparar v 0)))

(defn dividir
  "Valor ÷ n com arredondamento HALF_UP (ticket médio). n zero dá \"0.00\"."
  [valor n]
  (if (zero? n)
    zero
    (texto (.divide (bd valor) (BigDecimal/valueOf n) 2 RoundingMode/HALF_UP))))

(defn aplicar-percentual
  "`pct`% de `valor` (pct inteiro ou com uma casa, \"12,5\"), HALF_UP."
  [valor pct]
  (texto (.setScale (.divide (.multiply (bd valor) (BigDecimal. (str/replace (str pct) "," ".")))
                             (BigDecimal/valueOf 100))
                    2 RoundingMode/HALF_UP)))

(defn percentual
  "Participação de `parte` em `todo`, em %, com uma casa (\"42.5\")."
  [parte todo]
  (if (zero? (comparar todo 0))
    "0.0"
    (.toPlainString (.divide (.multiply (bd parte) (BigDecimal/valueOf 100)) (bd todo) 1 RoundingMode/HALF_UP))))

(defn decimal-br
  "\"1234.50\" -> \"1234,50\" (CSV para planilhas pt-BR)."
  [v]
  (str/replace (texto (bd v)) "." ","))

(defn para-formulario
  "\"4.50\" -> \"4,50\" para reexibir num campo."
  [v]
  (if (str/blank? (str v)) "" (decimal-br v)))
