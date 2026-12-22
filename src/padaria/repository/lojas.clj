;; padaria.repository.lojas — lojas da rede e seus terminais (caixas físicos).
;;
;; Cada loja pertence a uma região da rede e tem endereço, fuso horário e
;; horário de funcionamento (abre/fecha como "HH:MM").
;; Cada terminal tem no máximo um caixa aberto (índice único parcial
;; caixas_um_aberto_por_terminal). Terminais são desativados, nunca apagados,
;; porque caixas e vendas antigas apontam para eles.
(ns padaria.repository.lojas
  (:require [padaria.db.postgres :as pg]))

(def ^:private colunas-terminal
  (str "SELECT t.id, t.nome, t.ativo, t.loja_id, l.nome AS loja,"
       " EXISTS (SELECT 1 FROM caixas c WHERE c.terminal_id = t.id AND c.fechado_em IS NULL) AS caixa_aberto"
       " FROM terminais t JOIN lojas l ON l.id = t.loja_id"))

(def ^:private colunas-loja
  (str "SELECT l.id, l.nome, l.cnpj, l.cidade, l.endereco, l.fuso, r.nome AS regiao,"
       " to_char(l.abre, 'HH24:MI') AS abre, to_char(l.fecha, 'HH24:MI') AS fecha"
       " FROM lojas l JOIN regioes r ON r.id = l.regiao_id"))

(defn listar
  "Lojas em ordem de nome, cada uma com :terminais (ativos primeiro)."
  [db]
  (let [lojas (pg/consultar db (str colunas-loja " ORDER BY lower(l.nome), l.id") [])
        terminais (pg/consultar db (str colunas-terminal " ORDER BY t.ativo DESC, lower(t.nome), t.id") [])]
    (mapv (fn [l] (assoc l :terminais (filterv #(= (:id l) (:loja_id %)) terminais))) lojas)))

(defn regioes
  "Nomes das regiões da rede, em ordem."
  [db]
  (mapv :nome (pg/consultar db "SELECT nome FROM regioes ORDER BY lower(nome)" [])))

(defn- regiao-id!
  "Id da região `nome` (sem diferenciar caixa), criada se ainda não existe."
  [db nome]
  (pg/executar! db (str "INSERT INTO regioes (rede_id, nome) SELECT min(id), ? FROM redes"
                        " ON CONFLICT (rede_id, lower(nome)) DO NOTHING")
                [nome])
  (:id (pg/consultar-um db "SELECT id FROM regioes WHERE lower(nome) = lower(?)" [nome])))

(defn criar!
  "Cadastra a loja validada na região pedida (criada se nova), numa
  transação; o gatilho dá à loja saldo 0 de cada produto. Devolve o id.
  Lança SQLException 23505 para nome ou CNPJ repetido."
  [db {:keys [nome cnpj cidade regiao endereco fuso abre fecha]}]
  (pg/transacao
   db
   (fn [tx]
     (:id (pg/consultar-um tx (str "INSERT INTO lojas (nome, cnpj, cidade, regiao_id, endereco, fuso, abre, fecha)"
                                   " VALUES (?, ?, ?, ?, ?, ?, CAST(? AS time), CAST(? AS time)) RETURNING id")
                           [nome cnpj cidade (regiao-id! tx regiao) endereco fuso abre fecha])))))

(defn matriz-id
  "A loja Matriz (menor id): recebe os pedidos do iFood e é a loja de quem
  ainda não escolheu terminal."
  [db]
  (:id (pg/consultar-um db "SELECT min(id) AS id FROM lojas" [])))

(defn buscar
  [db id]
  (pg/consultar-um db (str colunas-loja " WHERE l.id = ?") [id]))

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
  "Vendas pagas de hoje, no fuso de cada loja, por loja: [{:loja :n :total}],
  incluindo lojas sem vendas."
  [db]
  (pg/consultar db (str "SELECT l.id, l.nome AS loja, COUNT(v.id) AS n, COALESCE(SUM(v.total), 0)::text AS total"
                        " FROM lojas l LEFT JOIN vendas v ON v.loja_id = l.id AND v.status = 'PAGA'"
                        " AND (v.criado_em AT TIME ZONE l.fuso)::date = (now() AT TIME ZONE l.fuso)::date"
                        " GROUP BY l.id, l.nome ORDER BY SUM(v.total) DESC NULLS LAST, lower(l.nome)")
                []))
