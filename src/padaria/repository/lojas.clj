;; padaria.repository.lojas — lojas da rede e seus terminais (caixas físicos).
;;
;; Cada terminal tem no máximo um caixa aberto (índice único parcial
;; caixas_um_aberto_por_terminal). Terminais são desativados, nunca apagados,
;; porque caixas e vendas antigas apontam para eles.
(ns padaria.repository.lojas
  (:require [padaria.db.postgres :as pg]))

(def ^:private colunas-terminal
  (str "SELECT t.id, t.nome, t.ativo, t.loja_id, l.nome AS loja,"
       " EXISTS (SELECT 1 FROM caixas c WHERE c.terminal_id = t.id AND c.fechado_em IS NULL) AS caixa_aberto"
       " FROM terminais t JOIN lojas l ON l.id = t.loja_id"))

(defn listar
  "Lojas em ordem de nome, cada uma com :terminais (ativos primeiro)."
  [db]
  (let [lojas (pg/consultar db "SELECT id, nome, cnpj, cidade FROM lojas ORDER BY lower(nome), id" [])
        terminais (pg/consultar db (str colunas-terminal " ORDER BY t.ativo DESC, lower(t.nome), t.id") [])]
    (mapv (fn [l] (assoc l :terminais (filterv #(= (:id l) (:loja_id %)) terminais))) lojas)))

(defn criar!
  "Cadastra a loja validada. Devolve o id. Lança SQLException 23505 para nome
  ou CNPJ repetido."
  [db {:keys [nome cnpj cidade]}]
  (:id (pg/consultar-um db "INSERT INTO lojas (nome, cnpj, cidade) VALUES (?, ?, ?) RETURNING id"
                        [nome cnpj cidade])))

(defn buscar
  [db id]
  (pg/consultar-um db "SELECT id, nome, cnpj, cidade FROM lojas WHERE id = ?" [id]))

(defn criar-terminal!
  "Cadastra o terminal `nome` na loja. Devolve o id. Lança SQLException 23505
  para nome repetido na mesma loja."
  [db loja-id nome]
  (:id (pg/consultar-um db "INSERT INTO terminais (loja_id, nome) VALUES (?, ?) RETURNING id" [loja-id nome])))

(defn terminal
  "Terminal `id` com o nome da loja, ou nil."
  [db id]
  (pg/consultar-um db (str colunas-terminal " WHERE t.id = ?") [id]))

(defn terminais-ativos
  "Terminais ativos de todas as lojas, agrupáveis por :loja."
  [db]
  (pg/consultar db (str colunas-terminal " WHERE t.ativo ORDER BY lower(l.nome), lower(t.nome), t.id") []))

(defn desativar-terminal!
  "Desativa o terminal se ele não tiver caixa aberto. Devolve true se mudou."
  [db id]
  (= 1 (pg/executar! db (str "UPDATE terminais SET ativo = false WHERE id = ? AND ativo"
                             " AND NOT EXISTS (SELECT 1 FROM caixas WHERE terminal_id = ? AND fechado_em IS NULL)")
                     [id id])))

(defn vendas-hoje
  "Vendas pagas de hoje (fuso de São Paulo) por loja: [{:loja :n :total}],
  incluindo lojas sem vendas."
  [db]
  (pg/consultar db (str "SELECT l.id, l.nome AS loja, COUNT(v.id) AS n, COALESCE(SUM(v.total), 0)::text AS total"
                        " FROM lojas l LEFT JOIN vendas v ON v.loja_id = l.id AND v.status = 'PAGA'"
                        " AND (v.criado_em AT TIME ZONE 'America/Sao_Paulo')::date"
                        " = (now() AT TIME ZONE 'America/Sao_Paulo')::date"
                        " GROUP BY l.id, l.nome ORDER BY SUM(v.total) DESC NULLS LAST, lower(l.nome)")
                []))
