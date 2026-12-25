;; bakery.services.register — abertura, sangria, suprimento e fechamento do caixa
;; de um terminal.
;;
;; Cada operação grava os dados e a auditoria (e, no fechamento, o e-mail ao
;; gerente pela outbox) numa única transação. Recebe o terminal já resolvido
;; pela sessão; não conhece a requisição HTTP.
(ns bakery.services.register
  (:require [clojure.string :as str]
            [bakery.db.postgres :as pg]
            [bakery.util.format :as format]
            [bakery.model.sale :as sale]
            [bakery.repository.audit :as audit]
            [bakery.repository.register :as repo]
            [bakery.repository.outbox :as outbox]))

(defn reconciliation
  "Conferência da gaveta do `register`: fundo, vendas por forma, movimentos e,
  com `counted`, a diferença."
  [db register counted]
  (sale/closing {:cash_float (:change_float register) :totals (repo/totals-by-method db (:id register))
                     :movements (repo/movements db (:id register)) :counted counted}))

(defn open!
  "Abre o caixa do `terminal` ({:id :name :store}) com o `cash_float` de troco.
  Devolve {:id id} ou :already-open se o terminal já tem caixa aberto."
  [db user terminal cash_float]
  (try
    (pg/transaction db
                  (fn [tx]
                    (let [id (repo/open! tx (:id terminal) (:id user) cash_float)]
                      (audit/record! tx user "register.open" "register" id
                                      (str (:store terminal) " · " (:name terminal) " · fundo de troco " cash_float))
                      {:id id})))
    (catch Exception e
      (if (pg/uniqueness-violation? e)
        :already-open
        (throw e)))))

(def movement-kinds #{"withdrawal" "deposit"})

(defn post!
  "Lança sangria ou suprimento ({:kind :value :reason}, já validados) no
  caixa `register-id`, se ele ainda estiver aberto. Devolve true se lançou."
  [db user register-id {:keys [kind value reason] :as movement}]
  (pg/transaction
   db
   (fn [tx]
     (when (repo/hold-open! tx register-id)
       (let [id (repo/post! tx register-id movement (:id user))]
         (audit/record! tx user (str "register." kind) "register" register-id
                         (str value " — " reason " (lançamento " id ")"))
         true)))))

(defn- closing-email
  "Texto do e-mail de fechamento para o gerente."
  [register conf user]
  (str/join "\n"
            (concat [(str "Caixa #" (:id register) " (" (:store register) " · " (:terminal register) ") fechado por "
                          (:name user) ".")
                     (str "Aberto em " (format/date-time (:opened_at register)) " por " (:opened_by register) ".")
                     ""
                     (str "Fundo de troco: " (format/currency (:cash_float conf)))]
                    (map #(str (:label %) ": " (format/currency (:total %)) " (" (:n %) " vendas)") (:payment_methods conf))
                    [(str "Suprimentos: " (format/currency (:deposits conf)))
                     (str "Sangrias: " (format/currency (:withdrawals conf)))
                     (str "Total vendido: " (format/currency (:total_sales conf)))
                     ""
                     (str "Dinheiro esperado na gaveta: " (format/currency (:expected_cash conf)))
                     (str "Dinheiro contado: " (format/currency (:counted_cash conf)))
                     (str "Diferença: " (format/currency (:difference conf)))])))

(defn close!
  "Fecha o caixa aberto no terminal `terminal-id` com o dinheiro `counted`,
  enfileira o resumo para `manager-email` e audita. Devolve {:id register-id},
  :no-register ou :pix-pending (há PIX a confirmar ou cancelar)."
  [db user terminal-id counted note manager-email]
  (pg/transaction
   db
   (fn [tx]
     (if-let [c (repo/opened tx terminal-id)]
       (if (pos? (repo/pending-pix tx (:id c)))
         :pix-pending
         (let [conf (reconciliation tx c counted)]
           (when (repo/close! tx (:id c) (:id user)
                               {:expected (:expected_cash conf) :counted counted :note note})
             (outbox/email! tx manager-email
                            (str "Fechamento do caixa #" (:id c) " · " (:store c) " · " (:terminal c))
                            (closing-email c conf user))
             (audit/record! tx user "register.close" "register" (:id c)
                             (str "esperado " (:expected_cash conf) ", contado " counted
                                  ", diferença " (:difference conf))))
           {:id (:id c)}))
       :no-register))))
