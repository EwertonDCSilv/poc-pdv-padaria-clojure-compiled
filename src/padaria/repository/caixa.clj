;; padaria.repository.caixa — abertura, sangria/suprimento e fechamento do caixa.
;;
;; Cada terminal tem no máximo um caixa aberto (índice único parcial
;; caixas_um_aberto_por_terminal); terminais diferentes vendem ao mesmo tempo.
;; Valores monetários saem como strings decimais e datas como ISO-8601 UTC.
(ns padaria.repository.caixa
  (:require [padaria.db.postgres :as pg]))

(def ^:private iso "'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"'")

(def ^:private colunas
  (str "SELECT c.id, c.fundo_troco::text AS fundo_troco,"
       " to_char(c.aberto_em AT TIME ZONE 'UTC', " iso ") AS aberto_em,"
       " to_char(c.fechado_em AT TIME ZONE 'UTC', " iso ") AS fechado_em,"
       " c.esperado_dinheiro::text AS esperado_dinheiro, c.contado_dinheiro::text AS contado_dinheiro,"
       " c.observacao, ua.nome AS aberto_por, uf.nome AS fechado_por,"
       " c.terminal_id, t.nome AS terminal, t.loja_id, l.nome AS loja"
       " FROM caixas c LEFT JOIN usuarios ua ON ua.id = c.aberto_por"
       " LEFT JOIN usuarios uf ON uf.id = c.fechado_por"
       " JOIN terminais t ON t.id = c.terminal_id JOIN lojas l ON l.id = t.loja_id"))

(defn aberto
  "O caixa aberto no terminal `terminal-id`, ou nil."
  [db terminal-id]
  (pg/consultar-um db (str colunas " WHERE c.fechado_em IS NULL AND c.terminal_id = ?"
                         (when (:tx-conexao db) " FOR UPDATE OF c")) [terminal-id]))

(defn travar-aberto!
  "Trava o caixa na transação antes de vender, lançar, confirmar ou fechar.
  A mesma ordem (caixa -> venda -> produto) evita ciclos entre esses fluxos."
  [db id]
  (when-not (:tx-conexao db)
    (throw (ex-info "Lock de caixa exige transação" {:kind :sem-transacao})))
  (let [c (pg/consultar-um db "SELECT id, fechado_em FROM caixas WHERE id = ? FOR UPDATE" [id])]
    (when (and c (nil? (:fechado_em c))) c)))

(defn abertos
  "Quantidade de caixas abertos em toda a rede."
  [db]
  (:n (pg/consultar-um db "SELECT COUNT(*) AS n FROM caixas WHERE fechado_em IS NULL" [])))

(defn buscar
  [db id]
  (pg/consultar-um db (str colunas " WHERE c.id = ?") [id]))

(defn historico
  "Últimos caixas fechados da loja `loja-id`."
  [db loja-id limite]
  (pg/consultar db (str colunas " WHERE c.fechado_em IS NOT NULL AND t.loja_id = ?"
                        " ORDER BY c.id DESC LIMIT CAST(? AS integer)")
                [loja-id limite]))

(defn abrir!
  "Abre o caixa do terminal com o fundo de troco `fundo`. Devolve o id. Lança
  SQLException 23505 se o terminal já tem um caixa aberto."
  [db terminal-id usuario-id fundo]
  (:id (pg/consultar-um db (str "INSERT INTO caixas (terminal_id, aberto_por, fundo_troco)"
                                " VALUES (?, ?, CAST(? AS numeric)) RETURNING id")
                        [terminal-id usuario-id fundo])))

(defn lancar!
  "Registra sangria ou suprimento no caixa `caixa-id`."
  [db caixa-id {:keys [tipo valor motivo]} usuario-id]
  (:id (pg/consultar-um db (str "INSERT INTO caixa_movimentos (caixa_id, tipo, valor, motivo, usuario_id)"
                                " VALUES (?, ?, CAST(? AS numeric), ?, ?) RETURNING id")
                        [caixa-id tipo valor motivo usuario-id])))

(defn movimentos
  [db caixa-id]
  (pg/consultar db (str "SELECT m.id, m.tipo, m.valor::text AS valor, m.motivo, u.nome AS usuario,"
                        " to_char(m.criado_em AT TIME ZONE 'UTC', " iso ") AS criado_em"
                        " FROM caixa_movimentos m LEFT JOIN usuarios u ON u.id = m.usuario_id"
                        " WHERE m.caixa_id = ? ORDER BY m.id")
                [caixa-id]))

(defn totais-por-forma
  "[{:forma :n :total}] das vendas PAGAS do caixa."
  [db caixa-id]
  (pg/consultar db (str "SELECT forma, COUNT(*) AS n, SUM(total)::text AS total FROM vendas"
                        " WHERE caixa_id = ? AND status = 'PAGA' GROUP BY forma ORDER BY forma")
                [caixa-id]))

(defn fechar!
  "Fecha o caixa `id` se ainda estiver aberto. Devolve true se fechou."
  [db id usuario-id {:keys [esperado contado observacao]}]
  (= 1 (pg/executar! db (str "UPDATE caixas SET fechado_em = now(), fechado_por = ?,"
                             " esperado_dinheiro = CAST(? AS numeric), contado_dinheiro = CAST(? AS numeric),"
                             " observacao = ? WHERE id = ? AND fechado_em IS NULL")
                     [usuario-id esperado contado observacao id])))

(defn pendentes-pix
  "Quantidade de vendas PIX ainda pendentes no caixa."
  [db caixa-id]
  (:n (pg/consultar-um db "SELECT COUNT(*) AS n FROM vendas WHERE caixa_id = ? AND status = 'PENDENTE'"
                       [caixa-id])))
