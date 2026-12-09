;; padaria.repository.auditoria — trilha de auditoria das ações do painel.
;;
;; Guarda quem fez, o quê, em qual registro e quando. O nome do usuário é
;; copiado para a linha, então a trilha sobrevive à exclusão da conta.
(ns padaria.repository.auditoria
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]))

(defn- limitar [s n]
  (when s
    (let [s (str s)]
      (if (> (count s) n) (subs s 0 n) s))))

(defn registrar!
  "Grava a ação `acao` (\"produto.criar\") de `usuario` (mapa com :id :nome,
  ou nil) sobre `entidade`/`entidade-id`, com um `detalhe` livre."
  [db usuario acao entidade entidade-id detalhe]
  (pg/executar! db (str "INSERT INTO auditoria (usuario_id, usuario_nome, acao, entidade, entidade_id, detalhe)"
                        " VALUES (?, ?, ?, ?, ?, ?)")
                [(:id usuario) (limitar (:nome usuario) 120) acao entidade entidade-id (limitar detalhe 500)]))

(defn listar
  "Até 200 registros mais recentes; `filtro` pode ter :acao (prefixo, como
  \"venda\") e :usuario (trecho do nome)."
  [db {:keys [acao usuario]}]
  (pg/consultar db (str "SELECT id, usuario_nome, acao, entidade, entidade_id, detalhe,"
                        " to_char(criado_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS criado_em"
                        " FROM auditoria WHERE acao LIKE ? AND COALESCE(usuario_nome, '') ILIKE ?"
                        " ORDER BY criado_em DESC, id DESC LIMIT 200")
                [(str (str/trim (str acao)) "%") (str "%" (str/trim (str usuario)) "%")]))

(defn acoes
  "Prefixos de ação existentes (\"caixa\", \"produto\"...), para o filtro."
  [db]
  (mapv :prefixo (pg/consultar db (str "SELECT DISTINCT split_part(acao, '.', 1) AS prefixo"
                                       " FROM auditoria ORDER BY 1")
                               [])))
