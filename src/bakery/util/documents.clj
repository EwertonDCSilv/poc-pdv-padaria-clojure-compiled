;; bakery.util.documents — CPF e CNPJ conferidos pelo Caelum Stella.
;;
;; Os validadores do Stella (br.com.caelum.stella.validation) rodam na JVM pela
;; ponte --jvm-interop. Eles conferem os dígitos verificadores e recusam
;; sequências repetidas como 111.111.111-11. Aqui os documentos circulam só
;; com dígitos; a máscara é aplicada na hora de exibir.
(ns bakery.util.documents
  (:require [clojure.string :as str])
  (:import (br.com.caelum.stella.validation CNPJValidator CPFValidator)))

(defn digits
  "Só os dígitos de `text`: \"529.982.247-25\" -> \"52998224725\"."
  [text]
  (str/replace (str text) #"[^0-9]" ""))

(defn- no-errors?
  "true quando o validador Stella `v` não aponta problemas em `number`."
  [v number]
  (.isEmpty (.invalidMessagesFor v number)))

(defn valid-cpf?
  "true para um CPF com 11 dígitos e verificadores corretos, com ou sem
  pontuação."
  [text]
  (let [d (digits text)]
    (and (= 11 (count d)) (no-errors? (CPFValidator.) d))))

(defn valid-cnpj?
  "true para um CNPJ com 14 dígitos e verificadores corretos, com ou sem
  pontuação."
  [text]
  (let [d (digits text)]
    (and (= 14 (count d)) (no-errors? (CNPJValidator.) d))))

(defn format-cpf
  "\"52998224725\" -> \"529.982.247-25\"; outro texto volta como veio."
  [cpf]
  (let [[_ a b c dv] (re-matches #"(\d{3})(\d{3})(\d{3})(\d{2})" (str cpf))]
    (if a (str a "." b "." c "-" dv) (str cpf))))

(defn format-cnpj
  "\"11222333000181\" -> \"11.222.333/0001-81\"; outro texto volta como veio."
  [cnpj]
  (let [[_ a b c d dv] (re-matches #"(\d{2})(\d{3})(\d{3})(\d{4})(\d{2})" (str cnpj))]
    (if a (str a "." b "." c "/" d "-" dv) (str cnpj))))

(defn mask-cpf
  "CPF para telas e cupons, sem expor o número inteiro: \"***.982.247-**\"."
  [cpf]
  (let [[_ b c] (re-matches #"\d{3}(\d{3})(\d{3})\d{2}" (str cpf))]
    (if b (str "***." b "." c "-**") "")))
