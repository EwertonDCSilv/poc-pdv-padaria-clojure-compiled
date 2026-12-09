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

(defn- erros
  "Mapa campo->mensagem dos campos inválidos; vazio quando tudo é válido."
  [{:keys [nome categoria preco estoque]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:nome (erro-nome nome)]
           [:categoria (erro-categoria categoria)]
           [:preco (erro-preco preco)]
           [:estoque (erro-estoque estoque)]]))

(defn campos
  "Extrai os campos editáveis de `form` (mapa keyword->string) sem validar."
  [form]
  {:nome (texto form :nome)
   :categoria (texto form :categoria)
   :preco (texto form :preco)
   :estoque (texto form :estoque)})

(defn validar
  "Valida o formulário `form`. Devolve {:produto p} com o preço normalizado
  (vírgula -> ponto) e o estoque como long, ou {:erros e :campos c} para
  reexibir o formulário."
  [form]
  (let [c (campos form)
        e (erros c)]
    (if (empty? e)
      {:produto (assoc c
                       :preco (str/replace (:preco c) "," ".")
                       :estoque (Long/parseLong (:estoque c)))}
      {:erros e :campos c})))

(defn para-formulario
  "Campos de formulário a partir de um produto lido do banco."
  [produto]
  {:nome (:nome produto)
   :categoria (:categoria produto)
   :preco (str/replace (str (:preco produto)) "." ",")
   :estoque (str (:estoque produto))})

(defn estoque-baixo?
  "Verdadeiro quando restam menos de 10 unidades."
  [produto]
  (< (:estoque produto) 10))
