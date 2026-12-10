;; padaria.model.loja — validação do cadastro de lojas e terminais (caixas
;; físicos). Funções puras; o CNPJ é conferido pelo Caelum Stella.
(ns padaria.model.loja
  (:require [clojure.string :as str]
            [padaria.documentos :as documentos]))

(defn- texto [v] (str/trim (str v)))

(defn validar-loja
  "Valida {:nome :cnpj :cidade}. O CNPJ é opcional e fica só com dígitos.
  Devolve {:loja l} ou {:erros e :campos form}."
  [form]
  (let [nome (texto (:nome form))
        cnpj (texto (:cnpj form))
        cidade (texto (:cidade form))
        erros (cond-> {}
                (str/blank? nome) (assoc :nome "Informe o nome da loja.")
                (> (count nome) 80) (assoc :nome "Use no máximo 80 caracteres.")
                (and (not (str/blank? cnpj)) (not (documentos/cnpj-valido? cnpj)))
                (assoc :cnpj "CNPJ inválido: confira os 14 dígitos.")
                (> (count cidade) 80) (assoc :cidade "Use no máximo 80 caracteres."))]
    (if (empty? erros)
      {:loja {:nome nome
              :cnpj (when-not (str/blank? cnpj) (documentos/digitos cnpj))
              :cidade (if (str/blank? cidade) "São Paulo" cidade)}}
      {:erros erros :campos form})))

(defn validar-terminal
  "Valida {:nome} de um terminal. Devolve {:terminal t} ou {:erros e}."
  [form]
  (let [nome (texto (:nome form))]
    (cond
      (str/blank? nome) {:erros {:terminal "Informe o nome do terminal."}}
      (> (count nome) 40) {:erros {:terminal "Use no máximo 40 caracteres."}}
      :else {:terminal {:nome nome}})))
