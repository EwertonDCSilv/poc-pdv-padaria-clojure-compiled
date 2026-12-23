;; bakery.model.store — validação do cadastro de lojas e terminais (caixas
;; físicos). Funções puras; o CNPJ é conferido pelo Caelum Stella.
(ns bakery.model.store
  (:require [clojure.string :as str]
            [bakery.util.documents :as documents]))

(defn- text [v] (str/trim (str v)))

(def timezones
  "Fusos horários do Brasil aceitos no cadastro: [id rótulo]."
  [["America/Sao_Paulo" "Brasília (SP, RJ, MG, Sul, GO, DF, BA…)"]
   ["America/Manaus" "Amazonas (AM)"]
   ["America/Cuiaba" "Mato Grosso (MT)"]
   ["America/Campo_Grande" "Mato Grosso do Sul (MS)"]
   ["America/Porto_Velho" "Rondônia (RO)"]
   ["America/good_vista" "Roraima (RR)"]
   ["America/Rio_Branco" "Acre (AC)"]
   ["America/Noronha" "Fernando de Noronha"]])

(def ^:private valid-timezone? (set (map first timezones)))

(defn- hour
  "\"HH:MM\" (00:00 a 23:59), ou nil se inválido."
  [s]
  (when-let [[_ h m] (re-matches #"(\d{1,2}):(\d{2})" s)]
    (let [h (Long/parseLong h) m (Long/parseLong m)]
      (when (and (< h 24) (< m 60))
        (str (if (< h 10) "0" "") h ":" (if (< m 10) "0" "") m)))))

(defn- hours-error
  [opens closes]
  (cond
    (and (not (str/blank? opens)) (nil? (hour opens))) [:opens "Use o formato HH:MM, ex.: 06:30."]
    (and (not (str/blank? closes)) (nil? (hour closes))) [:closes "Use o formato HH:MM, ex.: 20:00."]
    (and (hour opens) (hour closes) (>= (compare (hour opens) (hour closes)) 0))
    [:closes "O fechamento deve ser depois da abertura."]))

(defn validate-store
  "Valida {:name :cnpj :city :region :address :timezone :opens :closes}. O CNPJ
  é opcional e fica só com dígitos; região vazia vira \"Sem região\"; o fuso
  padrão é o de Brasília; os horários são opcionais. Devolve {:store l} ou
  {:errors e :fields form}."
  [form]
  (let [name (text (:name form))
        cnpj (text (:cnpj form))
        city (text (:city form))
        region (text (:region form))
        address (text (:address form))
        timezone (text (:timezone form))
        opens (text (:opens form))
        closes (text (:closes form))
        hours (hours-error opens closes)
        errors (cond-> {}
                (str/blank? name) (assoc :name "Informe o nome da loja.")
                (> (count name) 80) (assoc :name "Use no máximo 80 caracteres.")
                (and (not (str/blank? cnpj)) (not (documents/valid-cnpj? cnpj)))
                (assoc :cnpj "CNPJ inválido: confira os 14 dígitos.")
                (> (count city) 80) (assoc :city "Use no máximo 80 caracteres.")
                (> (count region) 60) (assoc :region "Use no máximo 60 caracteres.")
                (> (count address) 160) (assoc :address "Use no máximo 160 caracteres.")
                (and (not (str/blank? timezone)) (not (valid-timezone? timezone))) (assoc :timezone "Escolha um fuso da lista.")
                hours (assoc (first hours) (second hours)))]
    (if (empty? errors)
      {:store {:name name
              :cnpj (when-not (str/blank? cnpj) (documents/digits cnpj))
              :city (if (str/blank? city) "São Paulo" city)
              :region (if (str/blank? region) "Sem região" region)
              :address (when-not (str/blank? address) address)
              :timezone (if (str/blank? timezone) "America/Sao_Paulo" timezone)
              :opens (hour opens)
              :closes (hour closes)}}
      {:errors errors :fields form})))

(defn validate-terminal
  "Valida {:name} de um terminal. Devolve {:terminal t} ou {:errors e}."
  [form]
  (let [name (text (:name form))]
    (cond
      (str/blank? name) {:errors {:terminal "Informe o nome do terminal."}}
      (> (count name) 40) {:errors {:terminal "Use no máximo 40 caracteres."}}
      :else {:terminal {:name name}})))
