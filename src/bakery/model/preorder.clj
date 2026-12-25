;; bakery.model.preorder — encomendas com data de retirada (bolos, salgados
;; para festa): validação, máquina de estados, agenda por dia e mensagens
;; ao cliente.
;;
;; Datas locais circulam como texto ISO sem fuso ("2026-12-10T14:30", sempre
;; America/Sao_Paulo): a ordem alfabética coincide com a cronológica, então
;; comparar e agrupar não precisa da JVM. java.time só confere se a data
;; existe (31/02 é inválido).
(ns bakery.model.preorder
  (:require [clojure.string :as str]
            [bakery.util.money :as d]
            [bakery.util.format :as format])
  (:import (java.time LocalDate)))

(def valid-statuses ["SCHEDULED" "IN_PRODUCTION" "READY" "DELIVERED" "CANCELLED"])

(def status-labels
  "Rótulo de cada status para filtros e títulos."
  {"SCHEDULED" "Agendadas" "IN_PRODUCTION" "Em produção" "READY" "Prontas"
   "DELIVERED" "Entregues" "CANCELLED" "Canceladas"})

(def ^:private transitions
  {"produce" {:from #{"SCHEDULED"} :to "IN_PRODUCTION"}
   "ready" {:from #{"SCHEDULED" "IN_PRODUCTION"} :to "READY"}
   "deliver" {:from #{"READY"} :to "DELIVERED"}
   "cancel" {:from #{"SCHEDULED" "IN_PRODUCTION" "READY"} :to "CANCELLED"}})

(defn transition
  "Novo status ao aplicar `action` em `status`, ou nil se proibido."
  [status action]
  (let [t (get transitions action)]
    (when (and t (contains? (:from t) status))
      (:to t))))

(defn possible-actions
  [status]
  (filterv #(transition status %) ["produce" "ready" "deliver" "cancel"]))

(defn- text [form k] (str/trim (str (get form k ""))))

(defn valid-date?
  "Verdadeiro se `s` é uma data AAAA-MM-DD que existe no calendário."
  [s]
  (boolean (and (re-matches #"\d{4}-\d{2}-\d{2}" (str s))
                (try (LocalDate/parse s) true (catch Exception _ false)))))

(defn- pickup-error
  [date hour now]
  (cond
    (not (valid-date? date)) "Informe a data de retirada."
    (not (re-matches #"([01]\d|2[0-3]):[0-5]\d" hour)) "Informe a hora como 14:30."
    (neg? (compare (str date "T" hour) now)) "A retirada precisa ser no futuro."
    :else nil))

(defn- errors
  [{:keys [customer phone email description value deposit date hour]} now]
  (let [v (d/normalize value)
        s (if (str/blank? deposit) d/zero (d/normalize deposit))]
    (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
            {}
            [[:customer (when (str/blank? customer) "Informe o nome do cliente.")]
             [:phone (when-not (re-matches #"[0-9 ()+-]{8,20}" phone) "Telefone inválido.")]
             [:email (when-not (or (str/blank? email) (re-matches #"[^@\s]+@[^@\s]+\.[^@\s]+" email)) "E-mail inválido.")]
             [:description (cond (str/blank? description) "Descreva a encomenda."
                               (> (count description) 500) "Use no máximo 500 caracteres."
                               :else nil)]
             [:value (when-not (and v (d/positive? v)) "Informe o valor total, como 120,00.")]
             [:deposit (cond (nil? s) "Sinal inválido."
                           (and v (pos? (d/compare s v))) "O sinal não pode passar do valor."
                           :else nil)]
             [:date (pickup-error date hour now)]])))

(defn fields
  [form]
  (into {} (map (fn [k] [k (text form k)])
                [:customer :phone :email :description :value :deposit :date :hour :note])))

(defn validate
  "Valida o formulário contra `now` (\"2026-12-09T15:00\", hora local).
  Devolve {:preorder e} com valores normalizados e :pickup local, ou
  {:errors e :fields c}."
  [form now]
  (let [c (fields form)
        e (errors c now)]
    (if (empty? e)
      {:preorder {:customer (:customer c) :phone (:phone c)
                   :email (when-not (str/blank? (:email c)) (str/lower-case (:email c)))
                   :description (:description c) :value (d/normalize (:value c))
                   :deposit (if (str/blank? (:deposit c)) d/zero (d/normalize (:deposit c)))
                   :pickup (str (:date c) "T" (:hour c))
                   :note (when-not (str/blank? (:note c)) (:note c))}}
      {:errors e :fields c})))

(defn balance
  "Quanto falta receber na retirada."
  [{:keys [value deposit]}]
  (d/subtract value deposit))

(defn texts
  "Encomenda lida do banco com os textos de exibição e dos e-mails
  (:pickup_text :value_text :deposit_text :balance_text)."
  [e]
  (assoc e
         :pickup_text (format/local-date-time (:local_pickup e))
         :value_text (format/currency (:value e))
         :deposit_text (format/currency (:deposit e))
         :balance_text (format/currency (:balance e))))

(defn agenda
  "Agrupa encomendas (com :day \"AAAA-MM-DD\" e :local_pickup) por dia, em
  ordem cronológica. `day-label` nomeia cada dia (\"Hoje\", \"Amanhã\"...)."
  [preorders day-label]
  (let [by-day (group-by :day preorders)]
    (mapv (fn [day]
            (let [xs (sort-by :local_pickup (get by-day day))]
              {:day day :label (day-label day) :preorders (vec xs)
               :total (apply d/add (map :value xs))}))
          (sort (keys by-day)))))

;; ----------------------------------------------------------- avisos ao cliente

(defmulti customer-notice
  "E-mail ao cliente quando a encomenda entra em `status`: {:subject :body}
  ou nil quando o status não avisa ninguém."
  (fn [status _preorder] status))

(defmethod customer-notice "SCHEDULED"
  [_ e]
  {:subject (str "Encomenda #" (:id e) " confirmada")
   :body (str "Olá, " (:customer e) "!\n\nRecebemos sua encomenda: " (:description e)
               "\nRetirada: " (:pickup_text e) "\nValor: " (:value_text e)
               "\nSinal pago: " (:deposit_text e) "\n\nObrigado pela preferência!")})

(defmethod customer-notice "READY"
  [_ e]
  {:subject (str "Sua encomenda #" (:id e) " está pronta")
   :body (str "Olá, " (:customer e) "!\n\nSua encomenda (" (:description e) ") está pronta para retirada."
               "\nFalta pagar: " (:balance_text e) "\n\nAté já!")})

(defmethod customer-notice "CANCELLED"
  [_ e]
  {:subject (str "Encomenda #" (:id e) " cancelada")
   :body (str "Olá, " (:customer e) ".\n\nSua encomenda (" (:description e) ") foi cancelada."
               " Em caso de dúvida, fale com a padaria.")})

(defmethod customer-notice :default [_ _] nil)

(defn reminder
  "E-mail de lembrete da véspera."
  [e]
  {:subject (str "Lembrete: retirada da encomenda #" (:id e))
   :body (str "Olá, " (:customer e) "!\n\nLembrete: sua encomenda (" (:description e) ") fica pronta para retirada em "
               (:pickup_text e) ".\nFalta pagar: " (:balance_text e) "\n\nTe esperamos!")})
