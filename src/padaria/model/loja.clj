;; padaria.model.loja — validação do cadastro de lojas e terminais (caixas
;; físicos). Funções puras; o CNPJ é conferido pelo Caelum Stella.
(ns padaria.model.loja
  (:require [clojure.string :as str]
            [padaria.util.documentos :as documentos]))

(defn- texto [v] (str/trim (str v)))

(def fusos
  "Fusos horários do Brasil aceitos no cadastro: [id rótulo]."
  [["America/Sao_Paulo" "Brasília (SP, RJ, MG, Sul, GO, DF, BA…)"]
   ["America/Manaus" "Amazonas (AM)"]
   ["America/Cuiaba" "Mato Grosso (MT)"]
   ["America/Campo_Grande" "Mato Grosso do Sul (MS)"]
   ["America/Porto_Velho" "Rondônia (RO)"]
   ["America/Boa_Vista" "Roraima (RR)"]
   ["America/Rio_Branco" "Acre (AC)"]
   ["America/Noronha" "Fernando de Noronha"]])

(def ^:private fuso-valido? (set (map first fusos)))

(defn- hora
  "\"HH:MM\" (00:00 a 23:59), ou nil se inválido."
  [s]
  (when-let [[_ h m] (re-matches #"(\d{1,2}):(\d{2})" s)]
    (let [h (Long/parseLong h) m (Long/parseLong m)]
      (when (and (< h 24) (< m 60))
        (str (if (< h 10) "0" "") h ":" (if (< m 10) "0" "") m)))))

(defn- erro-horario
  [abre fecha]
  (cond
    (and (not (str/blank? abre)) (nil? (hora abre))) [:abre "Use o formato HH:MM, ex.: 06:30."]
    (and (not (str/blank? fecha)) (nil? (hora fecha))) [:fecha "Use o formato HH:MM, ex.: 20:00."]
    (and (hora abre) (hora fecha) (>= (compare (hora abre) (hora fecha)) 0))
    [:fecha "O fechamento deve ser depois da abertura."]))

(defn validar-loja
  "Valida {:nome :cnpj :cidade :regiao :endereco :fuso :abre :fecha}. O CNPJ
  é opcional e fica só com dígitos; região vazia vira \"Sem região\"; o fuso
  padrão é o de Brasília; os horários são opcionais. Devolve {:loja l} ou
  {:erros e :campos form}."
  [form]
  (let [nome (texto (:nome form))
        cnpj (texto (:cnpj form))
        cidade (texto (:cidade form))
        regiao (texto (:regiao form))
        endereco (texto (:endereco form))
        fuso (texto (:fuso form))
        abre (texto (:abre form))
        fecha (texto (:fecha form))
        horario (erro-horario abre fecha)
        erros (cond-> {}
                (str/blank? nome) (assoc :nome "Informe o nome da loja.")
                (> (count nome) 80) (assoc :nome "Use no máximo 80 caracteres.")
                (and (not (str/blank? cnpj)) (not (documentos/cnpj-valido? cnpj)))
                (assoc :cnpj "CNPJ inválido: confira os 14 dígitos.")
                (> (count cidade) 80) (assoc :cidade "Use no máximo 80 caracteres.")
                (> (count regiao) 60) (assoc :regiao "Use no máximo 60 caracteres.")
                (> (count endereco) 160) (assoc :endereco "Use no máximo 160 caracteres.")
                (and (not (str/blank? fuso)) (not (fuso-valido? fuso))) (assoc :fuso "Escolha um fuso da lista.")
                horario (assoc (first horario) (second horario)))]
    (if (empty? erros)
      {:loja {:nome nome
              :cnpj (when-not (str/blank? cnpj) (documentos/digitos cnpj))
              :cidade (if (str/blank? cidade) "São Paulo" cidade)
              :regiao (if (str/blank? regiao) "Sem região" regiao)
              :endereco (when-not (str/blank? endereco) endereco)
              :fuso (if (str/blank? fuso) "America/Sao_Paulo" fuso)
              :abre (hora abre)
              :fecha (hora fecha)}}
      {:erros erros :campos form})))

(defn validar-terminal
  "Valida {:nome} de um terminal. Devolve {:terminal t} ou {:erros e}."
  [form]
  (let [nome (texto (:nome form))]
    (cond
      (str/blank? nome) {:erros {:terminal "Informe o nome do terminal."}}
      (> (count nome) 40) {:erros {:terminal "Use no máximo 40 caracteres."}}
      :else {:terminal {:nome nome}})))
