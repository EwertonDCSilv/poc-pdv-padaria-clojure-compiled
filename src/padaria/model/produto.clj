;; padaria.model.produto — regras de domínio do produto da padaria.
;;
;; Funções puras: sem banco nem HTTP. Recebem os campos do formulário (strings)
;; e devolvem um produto normalizado ou o mapa de erros por campo.
(ns padaria.model.produto
  (:require [clojure.string :as str]))

(def categorias
  "Categorias aceitas, na ordem exibida no formulário."
  ["Pães" "Salgados" "Doces" "Bolos" "Bebidas" "Outros"])

(def ^:private max-nome 120)

(defn- texto
  "Valor do campo `k` de `campos`, sem espaços nas pontas; \"\" se ausente."
  [campos k]
  (str/trim (str (get campos k ""))))

(defn- erro-nome
  [nome]
  (cond
    (str/blank? nome) "Informe o nome."
    (> (count nome) max-nome) (str "Use no máximo " max-nome " caracteres.")
    :else nil))

(defn- erro-categoria
  [categoria]
  (when-not (some #(= categoria %) categorias)
    "Escolha uma categoria da lista."))

(defn- erro-preco
  [preco]
  (when-not (re-matches #"\d{1,8}([.,]\d{1,2})?" preco)
    "Preço inválido: use números, como 4,50."))

(defn- erro-estoque
  [estoque]
  (when-not (re-matches #"\d{1,9}" estoque)
    "Estoque deve ser um número inteiro não negativo."))

(def minimo-padrao
  "Estoque mínimo quando o formulário não informa (ponto de reposição)."
  10)

(defn- erro-minimo
  [minimo]
  (when-not (or (str/blank? minimo) (re-matches #"\d{1,9}" minimo))
    "Estoque mínimo deve ser um número inteiro não negativo."))

(defn- erros
  "Mapa campo->mensagem dos campos inválidos; vazio quando tudo é válido."
  [{:keys [nome categoria preco estoque estoque_minimo]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:nome (erro-nome nome)]
           [:categoria (erro-categoria categoria)]
           [:preco (erro-preco preco)]
           [:estoque (erro-estoque estoque)]
           [:estoque_minimo (erro-minimo estoque_minimo)]]))

(defn campos
  "Extrai os campos editáveis de `form` (mapa keyword->string) sem validar."
  [form]
  {:nome (texto form :nome)
   :categoria (texto form :categoria)
   :preco (texto form :preco)
   :estoque (texto form :estoque)
   :estoque_minimo (texto form :estoque_minimo)})

(defn validar
  "Valida o formulário `form`. Devolve {:produto p} com o preço normalizado
  (vírgula -> ponto), o estoque e o estoque mínimo (padrão 10) como long, ou
  {:erros e :campos c} para reexibir o formulário."
  [form]
  (let [c (campos form)
        e (erros c)]
    (if (empty? e)
      {:produto (assoc c
                       :preco (str/replace (:preco c) "," ".")
                       :estoque (Long/parseLong (:estoque c))
                       :estoque_minimo (if (str/blank? (:estoque_minimo c))
                                         minimo-padrao
                                         (Long/parseLong (:estoque_minimo c))))}
      {:erros e :campos c})))

(defn para-formulario
  "Campos de formulário a partir de um produto lido do banco."
  [produto]
  {:nome (:nome produto)
   :categoria (:categoria produto)
   :preco (str/replace (str (:preco produto)) "." ",")
   :estoque (str (:estoque produto))
   :estoque_minimo (str (or (:estoque_minimo produto) minimo-padrao))})

(defn estoque-baixo?
  "Verdadeiro quando o estoque está abaixo do mínimo do produto (10 se o
  mínimo não veio)."
  [produto]
  (< (:estoque produto) (or (:estoque_minimo produto) minimo-padrao)))

(def tipos-movimento
  "Lançamentos manuais de estoque: [valor rótulo]."
  [["entrada" "Entrada (compra ou produção)"] ["perda" "Perda (vencido, quebra)"] ["ajuste" "Ajuste de inventário (+/−)"]])

(defn validar-movimento
  "Valida um lançamento manual {:tipo :quantidade :motivo}. Entrada e perda
  usam quantidade positiva (a perda sai com sinal negativo); ajuste aceita
  sinal. Devolve {:movimento {:tipo :quantidade :motivo}} ou {:erro msg}."
  [{:keys [tipo quantidade motivo]}]
  (let [q (str/replace (str/trim (str quantidade)) " " "")
        motivo (str/trim (str motivo))
        n (when (re-matches #"[+-]?\d{1,6}" q) (Long/parseLong (str/replace q "+" "")))]
    (cond
      (not (some #(= tipo (first %)) tipos-movimento)) {:erro "Escolha o tipo de lançamento."}
      (or (nil? n) (zero? n)) {:erro "Informe uma quantidade diferente de zero."}
      (and (not= tipo "ajuste") (neg? n)) {:erro "Use quantidade positiva; o tipo define o sentido."}
      (str/blank? motivo) {:erro "Informe o motivo do lançamento."}
      (> (count motivo) 200) {:erro "Motivo muito longo (máximo 200 caracteres)."}
      :else {:movimento {:tipo tipo :quantidade (if (= tipo "perda") (- n) n) :motivo motivo}})))
