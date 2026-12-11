;; padaria.repository.produtos — persistência dos produtos (camada Model).
;;
;; Usa o adaptador padaria.db.postgres e devolve mapas {:id :nome :categoria
;; :preco :estoque :estoque_minimo}, com :preco como string decimal. O estoque
;; só muda pelo livro (padaria.repository.estoque): criar e editar registram
;; o movimento de entrada ou ajuste correspondente.
(ns padaria.repository.produtos
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]
            [padaria.repository.estoque :as estoque]))

(def ^:private colunas
  "SELECT id, nome, categoria, preco::text AS preco, estoque, estoque_minimo FROM produtos")

(defn listar
  "Produtos cujo nome contém `termo` (sem diferenciar caixa), por nome.
  `termo` vazio ou nil lista todos."
  [db termo]
  (let [filtro (str "%" (str/trim (str termo)) "%")]
    (pg/com-cache db [:produtos :listar filtro] 30000
                  #(pg/consultar db (str colunas " WHERE nome ILIKE ? ORDER BY nome, id") [filtro]))))

(defn buscar
  "Produto de `id` (long), ou nil."
  [db id]
  (pg/com-cache db [:produtos :buscar id] 30000
                #(pg/consultar-um db (str colunas " WHERE id = ?") [id])))

(defn buscar-ids
  "Produtos dos `ids` pedidos, sem repetição e em ordem de id. Lê o banco
  diretamente, inclusive dentro da transação da venda. Lista vazia não faz
  SQL; lotes de até 500 parâmetros limitam o tamanho de cada consulta."
  [db ids]
  (loop [restantes (sort (distinct ids))
         encontrados []]
    (if (empty? restantes)
      encontrados
      (let [lote (vec (take 500 restantes))
            linhas (pg/consultar db
                                 (str colunas " WHERE id IN ("
                                      (str/join "," (repeat (count lote) "?")) ") ORDER BY id")
                                 lote)]
        (recur (drop 500 restantes) (into encontrados linhas))))))

(defn criar!
  "Insere `produto` validado com o estoque inicial lançado como entrada no
  livro, numa transação. Devolve o id gerado."
  [db {:keys [nome categoria preco estoque estoque_minimo]} usuario-id]
  (pg/transacao
   db
   (fn [tx]
     (let [id (:id (pg/consultar-um
                    tx
                    (str "INSERT INTO produtos (nome, categoria, preco, estoque, estoque_minimo)"
                         " VALUES (?, ?, CAST(? AS numeric), 0, CAST(? AS integer)) RETURNING id")
                    [nome categoria preco estoque_minimo]))]
       (estoque/movimentar! tx {:produto-id id :quantidade estoque :tipo "entrada"
                                :motivo "estoque inicial" :usuario-id usuario-id})
       id))))

(defn atualizar!
  "Atualiza o produto `id` com `produto` validado; a diferença de estoque vira
  um ajuste no livro. Devolve true se o produto existia."
  [db id {:keys [nome categoria preco estoque estoque_minimo]} usuario-id]
  (pg/transacao
   db
   (fn [tx]
     (when-let [atual (:estoque (pg/consultar-um tx "SELECT estoque FROM produtos WHERE id = ? FOR UPDATE" [id]))]
       (pg/executar! tx (str "UPDATE produtos SET nome = ?, categoria = ?, preco = CAST(? AS numeric),"
                             " estoque_minimo = CAST(? AS integer) WHERE id = ?")
                     [nome categoria preco estoque_minimo id])
       (estoque/movimentar! tx {:produto-id id :quantidade (- estoque atual) :tipo "ajuste"
                                :motivo "edição do produto" :usuario-id usuario-id})
       true))))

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
