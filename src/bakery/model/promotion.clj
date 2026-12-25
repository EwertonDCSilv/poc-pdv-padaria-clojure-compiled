;; bakery.model.promotion — promoções do PDV: validação do cadastro e cálculo
;; do desconto de cada item da venda. Funções puras sobre dados; valores
;; monetários em strings decimais (bakery.util.money).
;;
;; Tipos:
;;   buy_x_pay_y  "leve 3, pague 2" num produto: a cada `buy` unidades,
;;               `buy - pague` saem de graça;
;;   horario     percentual de desconto entre `start_hour` (inclusive) e
;;               `end_hour` (exclusive), num produto, numa categoria ou na
;;               venda toda (pão do fim do dia).
;; Uma promoção pode ter vigência (`start`/`end`, datas inclusivas). Cada
;; item recebe só a promoção de maior desconto; promoções não se acumulam.
(ns bakery.model.promotion
  (:require [clojure.string :as str]
            [bakery.util.money :as d]))

(def kinds
  "Tipos de promoção, na ordem exibida: [valor rótulo]."
  [["buy_x_pay_y" "Leve X, pague Y"] ["hours" "Desconto por horário"]])

(def kind-names (into {} kinds))

(defn- text [v] (str/trim (str v)))

(defn- integer
  "Inteiro de até 3 dígitos digitado em `v`, ou nil."
  [v]
  (let [t (text v)]
    (when (re-matches #"\d{1,3}" t) (Long/parseLong t))))

(defn- optional-id
  "Id numérico de `v`, nil quando vazio e :invalid quando não é número."
  [v]
  (let [t (text v)]
    (cond
      (str/blank? t) nil
      (re-matches #"\d{1,18}" t) (Long/parseLong t)
      :else :invalid)))

(defn- day
  "Data AAAA-MM-DD de `v`, nil quando vazio e :invalid em outro formato."
  [v]
  (let [t (text v)]
    (cond
      (str/blank? t) nil
      (re-matches #"\d{4}-\d{2}-\d{2}" t) t
      :else :invalid)))

(defn- before?
  "true quando a data `a` vem antes de `b` (AAAA-MM-DD compara como texto)."
  [a b]
  (neg? (compare a b)))

(defn- buy-x-pay-y-errors
  [{:keys [product_id buy pay]}]
  (cond-> {}
    (not (integer? product_id)) (assoc :product_id "Escolha o produto da promoção.")
    (not (and buy (<= 2 buy) (<= buy 99))) (assoc :buy "Use de 2 a 99 unidades.")
    (not (and pay buy (<= 1 pay) (< pay buy))) (assoc :pay "Pague precisa ser ao menos 1 e menor que leve.")))

(defn- hours-errors
  [{:keys [product_id percent start_hour end_hour]}]
  (cond-> {}
    (= :invalid product_id) (assoc :product_id "Produto inválido.")
    (not (and percent (d/positive? percent) (<= (d/compare percent "90") 0)))
    (assoc :percent "Use um percentual de 1 a 90.")
    (not (and start_hour (<= 0 start_hour) (<= start_hour 23))) (assoc :start_hour "Hora inicial de 0 a 23.")
    (not (and end_hour start_hour (<= end_hour 24) (< start_hour end_hour)))
    (assoc :end_hour "Hora final de 1 a 24, depois da inicial.")))

(defn- general-errors
  [{:keys [name kind starts_on ends_on]}]
  (cond-> {}
    (str/blank? name) (assoc :name "Informe o nome da promoção.")
    (> (count name) 80) (assoc :name "Use no máximo 80 caracteres.")
    (not (contains? kind-names kind)) (assoc :kind "Escolha o tipo da promoção.")
    (= :invalid starts_on) (assoc :starts_on "Use a data no formato AAAA-MM-DD.")
    (= :invalid ends_on) (assoc :ends_on "Use a data no formato AAAA-MM-DD.")
    (and (string? starts_on) (string? ends_on) (before? ends_on starts_on)) (assoc :ends_on "O fim vem antes do início.")))

(defn- parse
  "Mapa da promoção a partir do formulário, ainda sem validar."
  [form]
  (let [kind (text (:kind form))
        pct (text (:percent form))]
    {:name (text (:name form))
     :kind kind
     :product_id (optional-id (:product_id form))
     :category (let [c (text (:category form))] (when-not (str/blank? c) c))
     :buy (integer (:buy form))
     :pay (integer (:pay form))
     :percent (when-not (str/blank? pct) (d/normalize pct))
     :start_hour (integer (:start_hour form))
     :end_hour (integer (:end_hour form))
     :starts_on (day (:starts_on form))
     :ends_on (day (:ends_on form))}))

(defn- kind-only
  "Mantém só os campos que valem para o tipo da promoção."
  [p]
  (if (= "buy_x_pay_y" (:kind p))
    (assoc p :category nil :percent nil :start_hour nil :end_hour nil)
    (assoc p :buy nil :pay nil)))

(defn validate
  "Valida o formulário de promoção. Devolve {:promotion p}, pronto para o
  banco, ou {:errors {campo mensagem} :fields form}."
  [form]
  (let [p (parse form)
        errors (merge (general-errors p)
                     (case (:kind p)
                       "buy_x_pay_y" (buy-x-pay-y-errors p)
                       "hours" (hours-errors p)
                       {}))]
    (if (empty? errors)
      {:promotion (kind-only p)}
      {:errors errors :fields form})))

(defn effective?
  "true quando a promoção `p` vale no `day` (AAAA-MM-DD) e na `hour` (0-23)."
  [p day hour]
  (and (not (false? (:active p)))
       (or (nil? (:starts_on p)) (not (before? day (:starts_on p))))
       (or (nil? (:ends_on p)) (not (before? (:ends_on p) day)))
       (or (not= "hours" (:kind p))
           (and (<= (:start_hour p) hour) (< hour (:end_hour p))))))

(defn- applies-to?
  "true quando a promoção `p` cobre o `item` (por produto ou categoria; uma
  promoção por horário sem produto nem categoria cobre a venda toda)."
  [p item]
  (cond
    (:product_id p) (= (:product_id p) (:product_id item))
    (:category p) (= (:category p) (:category item))
    :else (= "hours" (:kind p))))

(defn item-discount
  "Desconto que a promoção `p` dá ao `item` ({:quantity :unit_price
  :total}), em string decimal."
  [p item]
  (if (= "buy_x_pay_y" (:kind p))
    (let [gratis (* (quot (:quantity item) (:buy p)) (- (:buy p) (:pay p)))]
      (d/multiply (:unit_price item) gratis))
    (d/apply-percent (:total item) (:percent p))))

(defn- best
  "[desconto promoção] de maior desconto positivo entre `promotions` para o
  item, ou nil."
  [promotions item]
  (reduce (fn [current p]
            (let [v (item-discount p item)]
              (if (and (d/positive? v) (or (nil? current) (pos? (d/compare v (first current)))))
                [v p]
                current)))
          nil
          (filter #(applies-to? % item) promotions)))

(defn apply-promotions
  "Acrescenta a cada item :discount (string decimal) e :promotion (nome ou
  nil), escolhendo a promoção vigente de maior desconto no `day` e na `hour`."
  [items promotions day hour]
  (let [effective (filter #(effective? % day hour) promotions)]
    (mapv (fn [item]
            (if-let [[v p] (best effective item)]
              (assoc item :discount v :promotion (:name p))
              (assoc item :discount d/zero :promotion nil)))
          items)))

(defn- short-percent
  "\"30.00\" -> \"30\", \"12.50\" -> \"12,5\"."
  [pct]
  (let [t (str pct)]
    (str/replace (if (str/includes? t ".") (str/replace (str/replace t #"0+$" "") #"\.$" "") t) "." ",")))

(defn describe
  "Texto curto da regra: \"Leve 3, pague 2\" ou \"30% das 18h às 20h\"."
  [p]
  (if (= "buy_x_pay_y" (:kind p))
    (str "Leve " (:buy p) ", pague " (:pay p))
    (str (short-percent (:percent p)) "% das " (:start_hour p) "h às " (:end_hour p) "h")))
