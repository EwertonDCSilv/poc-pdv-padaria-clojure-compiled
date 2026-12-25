;; bakery.model.product — regras de domínio do produto da padaria.
;;
;; Funções puras: sem banco nem HTTP. Recebem os campos do formulário (strings)
;; e devolvem um produto normalizado ou o mapa de erros por campo.
(ns bakery.model.product
  (:require [clojure.string :as str]))

(def categories
  "Categorias aceitas, na ordem exibida no formulário."
  ["Pães" "Salgados" "Doces" "Bolos" "Bebidas" "Outros"])

(def ^:private max-name 120)

(defn- text
  "Valor do campo `k` de `fields`, sem espaços nas pontas; \"\" se ausente."
  [fields k]
  (str/trim (str (get fields k ""))))

(defn- name-error
  [name]
  (cond
    (str/blank? name) "Informe o nome."
    (> (count name) max-name) (str "Use no máximo " max-name " caracteres.")
    :else nil))

(defn- category-error
  [category]
  (when-not (some #(= category %) categories)
    "Escolha uma categoria da lista."))

(defn- price-error
  [price]
  (when-not (re-matches #"\d{1,8}([.,]\d{1,2})?" price)
    "Preço inválido: use números, como 4,50."))

(defn- stock-error
  [stock]
  (when-not (re-matches #"\d{1,9}" stock)
    "Estoque deve ser um número inteiro não negativo."))

(def default-minimum
  "Estoque mínimo quando o formulário não informa (ponto de reposição)."
  10)

(defn- minimum-error
  [minimum]
  (when-not (or (str/blank? minimum) (re-matches #"\d{1,9}" minimum))
    "Estoque mínimo deve ser um número inteiro não negativo."))

(defn- errors
  "Mapa campo->mensagem dos campos inválidos; vazio quando tudo é válido."
  [{:keys [name category price stock minimum_stock]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:name (name-error name)]
           [:category (category-error category)]
           [:price (price-error price)]
           [:stock (stock-error stock)]
           [:minimum_stock (minimum-error minimum_stock)]]))

(defn fields
  "Extrai os campos editáveis de `form` (mapa keyword->string) sem validar."
  [form]
  {:name (text form :name)
   :category (text form :category)
   :price (text form :price)
   :stock (text form :stock)
   :minimum_stock (text form :minimum_stock)})

(defn validate
  "Valida o formulário `form`. Devolve {:product p} com o preço normalizado
  (vírgula -> ponto), o estoque e o estoque mínimo (padrão 10) como long, ou
  {:errors e :fields c} para reexibir o formulário."
  [form]
  (let [c (fields form)
        e (errors c)]
    (if (empty? e)
      {:product (assoc c
                       :price (str/replace (:price c) "," ".")
                       :stock (Long/parseLong (:stock c))
                       :minimum_stock (if (str/blank? (:minimum_stock c))
                                         default-minimum
                                         (Long/parseLong (:minimum_stock c))))}
      {:errors e :fields c})))

(defn to-form
  "Campos de formulário a partir de um produto lido do banco."
  [product]
  {:name (:name product)
   :category (:category product)
   :price (str/replace (str (:price product)) "." ",")
   :stock (str (:stock product))
   :minimum_stock (str (or (:minimum_stock product) default-minimum))})

(defn low-stock?
  "Verdadeiro quando o estoque está abaixo do mínimo do produto (10 se o
  mínimo não veio)."
  [product]
  (< (:stock product) (or (:minimum_stock product) default-minimum)))

(def movement-kinds
  "Lançamentos manuais de estoque: [valor rótulo]."
  [["inbound" "Entrada (compra ou produção)"] ["loss" "Perda (vencido, quebra)"] ["adjustment" "Ajuste de inventário (+/−)"]])

(def kind-labels
  "Rótulo pt-BR de cada tipo de movimento do livro de estoque."
  {"inbound" "entrada" "loss" "perda" "adjustment" "ajuste" "sale" "venda"
   "reversal" "estorno" "order" "pedido" "cancellation" "cancelamento"})

(defn validate-movement
  "Valida um lançamento manual {:kind :quantity :reason}. Entrada e perda
  usam quantidade positiva (a perda sai com sinal negativo); ajuste aceita
  sinal. Devolve {:movement {:kind :quantity :reason}} ou {:error msg :field
  campo}, com o campo que precisa de correção."
  [{:keys [kind quantity reason]}]
  (let [q (str/replace (str/trim (str quantity)) " " "")
        reason (str/trim (str reason))
        n (when (re-matches #"[+-]?\d{1,6}" q) (Long/parseLong (str/replace q "+" "")))]
    (cond
      (not (some #(= kind (first %)) movement-kinds)) {:error "Escolha o tipo de lançamento." :field :kind}
      (or (nil? n) (zero? n)) {:error "Informe uma quantidade diferente de zero." :field :quantity}
      (and (not= kind "adjustment") (neg? n)) {:error "Use quantidade positiva; o tipo define o sentido." :field :quantity}
      (str/blank? reason) {:error "Informe o motivo do lançamento." :field :reason}
      (> (count reason) 200) {:error "Motivo muito longo (máximo 200 caracteres)." :field :reason}
      :else {:movement {:kind kind :quantity (if (= kind "loss") (- n) n) :reason reason}})))
