;; padaria.repository.promocoes — cadastro das promoções do PDV.
;;
;; As linhas saem no formato que padaria.model.promocao espera: percentual em
;; string decimal, horas inteiras e datas AAAA-MM-DD.
(ns padaria.repository.promocoes
  (:require [padaria.db.postgres :as pg]))

(def ^:private colunas
  (str "SELECT p.id, p.nome, p.tipo, p.produto_id, pr.nome AS produto, p.categoria, p.leve, p.pague,"
       " p.percentual::text AS percentual, p.hora_inicio, p.hora_fim,"
       " to_char(p.inicio, 'YYYY-MM-DD') AS inicio, to_char(p.fim, 'YYYY-MM-DD') AS fim, p.ativa"
       " FROM promocoes p LEFT JOIN produtos pr ON pr.id = p.produto_id"))

(defn listar
  "Todas as promoções, ativas primeiro e mais recentes antes."
  [db]
  (pg/consultar db (str colunas " ORDER BY p.ativa DESC, p.id DESC") []))

(defn ativas
  "Promoções ativas; a vigência por data e hora é conferida pelo modelo."
  [db]
  (pg/consultar db (str colunas " WHERE p.ativa ORDER BY p.id") []))

(defn criar!
  "Grava a promoção validada por model.promocao/validar. Devolve o id."
  [db usuario-id {:keys [nome tipo produto_id categoria leve pague percentual hora_inicio hora_fim inicio fim]}]
  (:id (pg/consultar-um
        db
        (str "INSERT INTO promocoes (nome, tipo, produto_id, categoria, leve, pague, percentual,"
             " hora_inicio, hora_fim, inicio, fim, criado_por) VALUES (?, ?, ?, ?, CAST(? AS integer),"
             " CAST(? AS integer), CAST(? AS numeric), CAST(? AS integer), CAST(? AS integer),"
             " CAST(? AS date), CAST(? AS date), ?) RETURNING id")
        [nome tipo produto_id categoria leve pague percentual hora_inicio hora_fim inicio fim usuario-id])))

(defn alternar!
  "Ativa a promoção desativada e vice-versa. Devolve o novo estado, ou nil
  quando a promoção não existe."
  [db id]
  (:ativa (pg/consultar-um db "UPDATE promocoes SET ativa = NOT ativa WHERE id = ? RETURNING ativa" [id])))

(defn buscar
  [db id]
  (pg/consultar-um db (str colunas " WHERE p.id = ?") [id]))
