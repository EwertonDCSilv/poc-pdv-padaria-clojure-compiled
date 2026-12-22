;; padaria.repository.produtos — persistência dos produtos (camada Model).
;;
;; Usa o adaptador padaria.db.postgres e devolve mapas {:id :nome :categoria
;; :preco :estoque :estoque_minimo}, com :preco como string decimal e
;; :estoque como o saldo da loja pedida (estoque_lojas). O estoque só muda
;; pelo livro (padaria.repository.estoque): criar e editar registram o
;; movimento de entrada ou ajuste correspondente na loja de quem editou.
(ns padaria.repository.produtos
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]
            [padaria.repository.estoque :as estoque]))

(def ^:private colunas
  (str "SELECT p.id, p.nome, p.categoria, p.preco::text AS preco, e.estoque, p.estoque_minimo FROM produtos p"
       " JOIN estoque_lojas e ON e.produto_id = p.id AND e.loja_id = ?"))

(defn listar
  "Produtos cujo nome contém `termo` (sem diferenciar caixa), por nome, com o
  estoque da loja `loja-id`. `termo` vazio ou nil lista todos."
  [db loja-id termo]
  (let [filtro (str "%" (str/trim (str termo)) "%")]
    (pg/com-cache db [:produtos :listar loja-id filtro] 30000
                  #(pg/consultar db (str colunas " WHERE p.nome ILIKE ? ORDER BY p.nome, p.id") [loja-id filtro]))))

(defn buscar
  "Produto de `id` (long) com o estoque da loja `loja-id`, ou nil."
  [db loja-id id]
  (pg/com-cache db [:produtos :buscar loja-id id] 30000
                #(pg/consultar-um db (str colunas " WHERE p.id = ?") [loja-id id])))

(defn buscar-ids
  "Produtos dos `ids` pedidos, sem repetição e em ordem de id, com o estoque
  da loja `loja-id`. Lê o banco diretamente, inclusive dentro da transação
  da venda. Lista vazia não faz SQL; lotes de até 500 parâmetros limitam o
  tamanho de cada consulta."
  [db loja-id ids]
  (loop [restantes (sort (distinct ids))
         encontrados []]
    (if (empty? restantes)
      encontrados
      (let [lote (vec (take 500 restantes))
            linhas (pg/consultar db
                                 (str colunas " WHERE p.id IN ("
                                      (str/join "," (repeat (count lote) "?")) ") ORDER BY p.id")
                                 (into [loja-id] lote))]
        (recur (drop 500 restantes) (into encontrados linhas))))))

(defn criar!
  "Insere `produto` validado com o estoque inicial lançado como entrada no
  livro da loja `loja-id`, numa transação; as outras lojas começam com 0.
  Devolve o id gerado."
  [db loja-id {:keys [nome categoria preco estoque estoque_minimo]} usuario-id]
  (pg/transacao
   db
   (fn [tx]
     (let [id (:id (pg/consultar-um
                    tx
                    (str "INSERT INTO produtos (nome, categoria, preco, estoque_minimo)"
                         " VALUES (?, ?, CAST(? AS numeric), CAST(? AS integer)) RETURNING id")
                    [nome categoria preco estoque_minimo]))]
       (estoque/movimentar! tx {:produto-id id :loja-id loja-id :quantidade estoque :tipo "entrada"
                                :motivo "estoque inicial" :usuario-id usuario-id})
       id))))

(defn atualizar!
  "Atualiza o produto `id` com `produto` validado; a diferença para o estoque
  da loja `loja-id` vira um ajuste no livro dessa loja. Devolve true se o
  produto existia."
  [db loja-id id {:keys [nome categoria preco estoque estoque_minimo]} usuario-id]
  (pg/transacao
   db
   (fn [tx]
     (when-let [atual (:estoque (pg/consultar-um tx (str "SELECT e.estoque FROM produtos p"
                                                         " JOIN estoque_lojas e ON e.produto_id = p.id AND e.loja_id = ?"
                                                         " WHERE p.id = ? FOR UPDATE")
                                                 [loja-id id]))]
       (pg/executar! tx (str "UPDATE produtos SET nome = ?, categoria = ?, preco = CAST(? AS numeric),"
                             " estoque_minimo = CAST(? AS integer) WHERE id = ?")
                     [nome categoria preco estoque_minimo id])
       (estoque/movimentar! tx {:produto-id id :loja-id loja-id :quantidade (- estoque atual) :tipo "ajuste"
                                :motivo "edição do produto" :usuario-id usuario-id})
       true))))

(defn excluir!
  "Remove o produto `id`. Devolve true se existia."
  [db id]
  (= 1 (pg/executar! db "DELETE FROM produtos WHERE id = ?" [id])))

(defn resumo
  "Totais do catálogo: quantidade de produtos e unidades em estoque na loja."
  [db loja-id]
  (pg/consultar-um
   db
   (str "SELECT COUNT(*) AS produtos, COALESCE(SUM(e.estoque), 0) AS unidades FROM produtos p"
        " JOIN estoque_lojas e ON e.produto_id = p.id AND e.loja_id = ?")
   [loja-id]))
