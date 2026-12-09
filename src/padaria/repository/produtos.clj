;; padaria.repository.produtos — persistência dos produtos (camada Model).
;;
;; Único lugar com SQL. Usa o adaptador padaria.db.postgres e devolve mapas
;; {:id :nome :categoria :preco :estoque}, com :preco como string decimal.
(ns padaria.repository.produtos
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]))

(def ^:private colunas
  "SELECT id, nome, categoria, preco::text AS preco, estoque FROM produtos")

(defn listar
  "Produtos cujo nome contém `termo` (sem diferenciar caixa), por nome.
  `termo` vazio ou nil lista todos."
  [db termo]
  (let [filtro (str "%" (str/trim (str termo)) "%")]
    (pg/consultar db (str colunas " WHERE nome ILIKE ? ORDER BY nome, id") [filtro])))

(defn buscar
  "Produto de `id` (long), ou nil."
  [db id]
  (pg/consultar-um db (str colunas " WHERE id = ?") [id]))

(defn criar!
  "Insere `produto` validado e devolve o id gerado."
  [db {:keys [nome categoria preco estoque]}]
  (:id (pg/consultar-um
        db
        (str "INSERT INTO produtos (nome, categoria, preco, estoque)"
             " VALUES (?, ?, CAST(? AS numeric), CAST(? AS integer)) RETURNING id")
        [nome categoria preco estoque])))

(defn atualizar!
  "Atualiza o produto `id` com `produto` validado. Devolve true se existia."
  [db id {:keys [nome categoria preco estoque]}]
  (= 1 (pg/executar!
        db
        (str "UPDATE produtos SET nome = ?, categoria = ?,"
             " preco = CAST(? AS numeric), estoque = CAST(? AS integer) WHERE id = ?")
        [nome categoria preco estoque id])))

(defn excluir!
  "Remove o produto `id`. Devolve true se existia."
  [db id]
  (= 1 (pg/executar! db "DELETE FROM produtos WHERE id = ?" [id])))

(defn resumo
  "Totais do catálogo: quantidade de produtos e unidades em estoque."
  [db]
  (pg/consultar-um
   db
   "SELECT COUNT(*) AS produtos, COALESCE(SUM(estoque), 0) AS unidades FROM produtos"
   []))
