;; bakery.model.sale — regras do PDV: itens, desconto, pagamento e
;; conferência do caixa. Funções puras sobre dados (valores em strings
;; decimais, via bakery.util.money).
;;
;; O preço vem sempre do catálogo do banco, nunca do formulário. As promoções
;; vigentes (bakery.model.promotion) descontam cada item antes do desconto
;; manual, que incide sobre o valor já com promoção. A liquidação é um
;; multimétodo por forma de pagamento: dinheiro confere o valor recebido e
;; calcula o troco; PIX fica PENDENTE até a confirmação; cartões são pagos na
;; maquininha e entram como PAGA. O CPF na nota é opcional e conferido pelo
;; Caelum Stella (bakery.util.documents).
(ns bakery.model.sale
  (:require [clojure.string :as str]
            [bakery.util.money :as d]
            [bakery.util.documents :as documents]
            [bakery.model.promotion :as promotion]))

(def payment-methods
  "Formas de pagamento do balcão, na ordem exibida: [valor rótulo]."
  [["cash" "Dinheiro"] ["debit" "Cartão de débito"] ["credit" "Cartão de crédito"] ["pix" "PIX"]])

(def method-names (into {} payment-methods))

(def status-labels
  "Rótulo pt-BR de cada status de venda."
  {"PAID" "PAGA" "PENDING" "PENDENTE" "CANCELLED" "CANCELADA"})

(def register-movement-labels
  "Rótulo pt-BR de cada tipo de movimento da gaveta."
  {"withdrawal" "sangria" "deposit" "suprimento"})

(def ^:private max-quantity 999)

(defn quantities
  "Mapa product-id -> quantidade a partir dos campos q_<id> do formulário.
  Ignora campos vazios, zero e não numéricos."
  [form]
  (reduce-kv (fn [acc k v]
               (let [[_ id] (re-matches #"q_(\d{1,18})" (name k))
                     v (str/trim (str v))]
                 (if (and id (re-matches #"\d{1,4}" v) (pos? (Long/parseLong v)))
                   (assoc acc (Long/parseLong id) (Long/parseLong v))
                   acc)))
             {}
             form))

(defn- item
  [catalog [id quantity]]
  (when-let [p (get catalog id)]
    {:product_id id :name (:name p) :category (:category p) :quantity quantity
     :unit_price (:price p) :total (d/multiply (:price p) quantity)}))

(defn- items-error
  [qs items]
  (cond
    (empty? qs) "Adicione ao menos um produto."
    (< (count items) (count qs)) "Um dos produtos não está mais no catálogo."
    (some #(> (:quantity %) max-quantity) items) (str "Use no máximo " max-quantity " unidades por item.")
    :else nil))

(defn discount
  "Desconto digitado como valor (\"2,00\") ou percentual (\"10%\") sobre
  `subtotal`. Devolve {:value v} ou {:error msg}."
  [text subtotal]
  (let [t (str/trim (str text))
        [_ pct] (re-matches #"(\d{1,2}(?:[.,]\d)?|100)\s*%" t)
        value (cond
                (str/blank? t) d/zero
                pct (d/apply-percent subtotal pct)
                :else (d/normalize t))]
    (cond
      (nil? value) {:error "Desconto inválido: use 2,00 ou 10%."}
      (pos? (d/compare value subtotal)) {:error "O desconto não pode passar do subtotal."}
      :else {:value value})))

(defmulti settle
  "Liquida a venda montada conforme a forma de pagamento. Devolve
  {:status \"PAGA\"|\"PENDENTE\" ...} ou {:error msg}."
  (fn [sale _received] (:method sale)))

(defmethod settle "cash"
  [sale received]
  ;; O compilador nativo não aceita desestruturação nos parâmetros de
  ;; defmethod (vira chamada não resolvida); por isso o let.
  (let [total (:total sale)
        r (if (str/blank? (str received)) total (d/normalize received))]
    (cond
      (nil? r) {:error "Valor recebido inválido."}
      (neg? (d/compare r total)) {:error "O valor recebido é menor que o total."}
      :else {:status "PAID" :received r :change_due (d/subtract r total)})))

(defmethod settle "pix"
  [_ _]
  {:status "PENDING"})

(defmethod settle :default
  [sale _]
  (if (contains? method-names (:method sale))
    {:status "PAID"}
    {:error "Escolha a forma de pagamento."}))

(defn receipt-cpf
  "CPF digitado para a nota: {:cpf \"52998224725\"}, {:cpf nil} quando vazio
  ou {:error msg} quando inválido."
  [text]
  (cond
    (str/blank? (str text)) {:cpf nil}
    (documents/valid-cpf? text) {:cpf (documents/digits text)}
    :else {:error "CPF inválido: confira os 11 dígitos."}))

(defn- sale-errors
  [{:keys [invalid-items discount method-error settlement cpf]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:items invalid-items]
           [:discount (:error discount)]
           [:method method-error]
           [:received (when-not method-error (:error settlement))]
           [:cpf (:error cpf)]]))

(defn build
  "Valida o formulário do PDV contra `catalog` (id -> produto do banco).
  `context` traz as promoções candidatas e o momento da venda: {:promotions
  [...] :day \"AAAA-MM-DD\" :hour 0-23}. Devolve {:sale v} com itens (cada
  um com :discount e :promotion), subtotal, promotion_discount, desconto
  manual, total, forma, CPF e a liquidação (status, recebido, troco), ou
  {:errors e}."
  ([form catalog] (build form catalog {}))
  ([form catalog {:keys [promotions day hour]}]
   (let [qs (quantities form)
         items (promotion/apply-promotions (vec (keep #(item catalog %) (sort-by first qs)))
                                 (or promotions []) (or day "") (or hour 0))
         subtotal (apply d/add (map :total items))
         promo (apply d/add (map :discount items))
         net (d/subtract subtotal promo)
         desc (discount (:discount form) net)
         total (d/subtract net (or (:value desc) d/zero))
         method (str/trim (str (:method form)))
         cpf (receipt-cpf (:cpf form))
         sale {:items items :subtotal subtotal :promotion_discount promo
                :discount (or (:value desc) d/zero) :total total :method method :cpf (:cpf cpf)}
         settlement (settle sale (:received form))
         errors (sale-errors {:invalid-items (items-error qs items) :discount desc
                             :method-error (when-not (contains? method-names method) "Escolha a forma de pagamento.")
                             :settlement settlement :cpf cpf})]
     (if (empty? errors)
       {:sale (merge sale settlement)}
       {:errors errors}))))

(defn- kind-sum
  [movements kind]
  (apply d/add (map :value (filter #(= kind (:kind %)) movements))))

(defn closing
  "Conferência do caixa. `totals`: [{:method :n :total}] das vendas PAGAS;
  `movements`: [{:kind \"sangria\"|\"suprimento\" :value}]. Com `counted`
  (dinheiro na gaveta), calcula a diferença (sobra positiva, falta negativa)."
  [{:keys [cash_float totals movements counted]}]
  (let [by-method (reduce (fn [acc {:keys [method total]}] (assoc acc method total)) {} totals)
        withdrawals (kind-sum movements "withdrawal")
        deposits (kind-sum movements "deposit")
        expected (d/subtract (d/add cash_float (get by-method "cash" d/zero) deposits) withdrawals)]
    (cond-> {:cash_float (d/add cash_float)
             :payment_methods (mapv (fn [[f label]] {:method f :label label :total (get by-method f d/zero)
                                            :n (or (some #(when (= f (:method %)) (:n %)) totals) 0)})
                           payment-methods)
             :total_sales (apply d/add (vals by-method))
             :withdrawals withdrawals
             :deposits deposits
             :expected_cash expected}
      counted (assoc :counted_cash counted
                     :difference (d/subtract counted expected)))))
