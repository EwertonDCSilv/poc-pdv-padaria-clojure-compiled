;; padaria.model.encomenda — encomendas com data de retirada (bolos, salgados
;; para festa): validação, máquina de estados, agenda por dia e mensagens
;; ao cliente.
;;
;; Datas locais circulam como texto ISO sem fuso ("2026-12-10T14:30", sempre
;; America/Sao_Paulo): a ordem alfabética coincide com a cronológica, então
;; comparar e agrupar não precisa da JVM. java.time só confere se a data
;; existe (31/02 é inválido).
(ns padaria.model.encomenda
  (:require [clojure.string :as str]
            [padaria.util.dinheiro :as d]
            [padaria.util.formato :as formato])
  (:import (java.time LocalDate)))

(def status-validos ["AGENDADA" "EM_PRODUCAO" "PRONTA" "ENTREGUE" "CANCELADA"])

(def rotulos-status
  "Rótulo de cada status para filtros e títulos."
  {"AGENDADA" "Agendadas" "EM_PRODUCAO" "Em produção" "PRONTA" "Prontas"
   "ENTREGUE" "Entregues" "CANCELADA" "Canceladas"})

(def ^:private transicoes
  {"produzir" {:de #{"AGENDADA"} :para "EM_PRODUCAO"}
   "pronta" {:de #{"AGENDADA" "EM_PRODUCAO"} :para "PRONTA"}
   "entregar" {:de #{"PRONTA"} :para "ENTREGUE"}
   "cancelar" {:de #{"AGENDADA" "EM_PRODUCAO" "PRONTA"} :para "CANCELADA"}})

(defn transicao
  "Novo status ao aplicar `acao` em `status`, ou nil se proibido."
  [status acao]
  (let [t (get transicoes acao)]
    (when (and t (contains? (:de t) status))
      (:para t))))

(defn acoes-possiveis
  [status]
  (filterv #(transicao status %) ["produzir" "pronta" "entregar" "cancelar"]))

(defn- texto [form k] (str/trim (str (get form k ""))))

(defn data-valida?
  "Verdadeiro se `s` é uma data AAAA-MM-DD que existe no calendário."
  [s]
  (boolean (and (re-matches #"\d{4}-\d{2}-\d{2}" (str s))
                (try (LocalDate/parse s) true (catch Exception _ false)))))

(defn- erro-retirada
  [data hora agora]
  (cond
    (not (data-valida? data)) "Informe a data de retirada."
    (not (re-matches #"([01]\d|2[0-3]):[0-5]\d" hora)) "Informe a hora como 14:30."
    (neg? (compare (str data "T" hora) agora)) "A retirada precisa ser no futuro."
    :else nil))

(defn- erros
  [{:keys [cliente telefone email descricao valor sinal data hora]} agora]
  (let [v (d/normalizar valor)
        s (if (str/blank? sinal) d/zero (d/normalizar sinal))]
    (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
            {}
            [[:cliente (when (str/blank? cliente) "Informe o nome do cliente.")]
             [:telefone (when-not (re-matches #"[0-9 ()+-]{8,20}" telefone) "Telefone inválido.")]
             [:email (when-not (or (str/blank? email) (re-matches #"[^@\s]+@[^@\s]+\.[^@\s]+" email)) "E-mail inválido.")]
             [:descricao (cond (str/blank? descricao) "Descreva a encomenda."
                               (> (count descricao) 500) "Use no máximo 500 caracteres."
                               :else nil)]
             [:valor (when-not (and v (d/positivo? v)) "Informe o valor total, como 120,00.")]
             [:sinal (cond (nil? s) "Sinal inválido."
                           (and v (pos? (d/comparar s v))) "O sinal não pode passar do valor."
                           :else nil)]
             [:data (erro-retirada data hora agora)]])))

(defn campos
  [form]
  (into {} (map (fn [k] [k (texto form k)])
                [:cliente :telefone :email :descricao :valor :sinal :data :hora :observacao])))

(defn validar
  "Valida o formulário contra `agora` (\"2026-12-09T15:00\", hora local).
  Devolve {:encomenda e} com valores normalizados e :retirada local, ou
  {:erros e :campos c}."
  [form agora]
  (let [c (campos form)
        e (erros c agora)]
    (if (empty? e)
      {:encomenda {:cliente (:cliente c) :telefone (:telefone c)
                   :email (when-not (str/blank? (:email c)) (str/lower-case (:email c)))
                   :descricao (:descricao c) :valor (d/normalizar (:valor c))
                   :sinal (if (str/blank? (:sinal c)) d/zero (d/normalizar (:sinal c)))
                   :retirada (str (:data c) "T" (:hora c))
                   :observacao (when-not (str/blank? (:observacao c)) (:observacao c))}}
      {:erros e :campos c})))

(defn saldo
  "Quanto falta receber na retirada."
  [{:keys [valor sinal]}]
  (d/subtrair valor sinal))

(defn textos
  "Encomenda lida do banco com os textos de exibição e dos e-mails
  (:retirada_texto :valor_texto :sinal_texto :saldo_texto)."
  [e]
  (assoc e
         :retirada_texto (formato/data-hora-local (:retirada_local e))
         :valor_texto (formato/moeda (:valor e))
         :sinal_texto (formato/moeda (:sinal e))
         :saldo_texto (formato/moeda (:saldo e))))

(defn agenda
  "Agrupa encomendas (com :dia \"AAAA-MM-DD\" e :retirada_local) por dia, em
  ordem cronológica. `rotulo-dia` nomeia cada dia (\"Hoje\", \"Amanhã\"...)."
  [encomendas rotulo-dia]
  (let [por-dia (group-by :dia encomendas)]
    (mapv (fn [dia]
            (let [xs (sort-by :retirada_local (get por-dia dia))]
              {:dia dia :rotulo (rotulo-dia dia) :encomendas (vec xs)
               :total (apply d/somar (map :valor xs))}))
          (sort (keys por-dia)))))

;; ----------------------------------------------------------- avisos ao cliente

(defmulti aviso-cliente
  "E-mail ao cliente quando a encomenda entra em `status`: {:assunto :corpo}
  ou nil quando o status não avisa ninguém."
  (fn [status _encomenda] status))

(defmethod aviso-cliente "AGENDADA"
  [_ e]
  {:assunto (str "Encomenda #" (:id e) " confirmada")
   :corpo (str "Olá, " (:cliente e) "!\n\nRecebemos sua encomenda: " (:descricao e)
               "\nRetirada: " (:retirada_texto e) "\nValor: " (:valor_texto e)
               "\nSinal pago: " (:sinal_texto e) "\n\nObrigado pela preferência!")})

(defmethod aviso-cliente "PRONTA"
  [_ e]
  {:assunto (str "Sua encomenda #" (:id e) " está pronta")
   :corpo (str "Olá, " (:cliente e) "!\n\nSua encomenda (" (:descricao e) ") está pronta para retirada."
               "\nFalta pagar: " (:saldo_texto e) "\n\nAté já!")})

(defmethod aviso-cliente "CANCELADA"
  [_ e]
  {:assunto (str "Encomenda #" (:id e) " cancelada")
   :corpo (str "Olá, " (:cliente e) ".\n\nSua encomenda (" (:descricao e) ") foi cancelada."
               " Em caso de dúvida, fale com a padaria.")})

(defmethod aviso-cliente :default [_ _] nil)

(defn lembrete
  "E-mail de lembrete da véspera."
  [e]
  {:assunto (str "Lembrete: retirada da encomenda #" (:id e))
   :corpo (str "Olá, " (:cliente e) "!\n\nLembrete: sua encomenda (" (:descricao e) ") fica pronta para retirada em "
               (:retirada_texto e) ".\nFalta pagar: " (:saldo_texto e) "\n\nTe esperamos!")})
