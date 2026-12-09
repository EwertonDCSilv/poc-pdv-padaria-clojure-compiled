;; padaria.repository.encomendas — persistência das encomendas.
;;
;; A retirada é gravada como TIMESTAMPTZ a partir da hora local de São Paulo e
;; lida de volta como texto local (:retirada_local "2026-12-10T14:30" e
;; :dia "2026-12-10").
(ns padaria.repository.encomendas
  (:require [padaria.db.postgres :as pg]))

(def ^:private fuso "'America/Sao_Paulo'")

(def ^:private colunas
  (str "SELECT e.id, e.cliente, e.telefone, e.email, e.descricao, e.valor::text AS valor,"
       " e.sinal::text AS sinal, (e.valor - e.sinal)::text AS saldo, e.status, e.observacao,"
       " to_char(e.retirada_em AT TIME ZONE " fuso ", 'YYYY-MM-DD\"T\"HH24:MI') AS retirada_local,"
       " to_char(e.retirada_em AT TIME ZONE " fuso ", 'YYYY-MM-DD') AS dia,"
       " to_char(e.retirada_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS retirada_em,"
       " to_char(e.criado_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS criado_em,"
       " u.nome AS criado_por"
       " FROM encomendas e LEFT JOIN usuarios u ON u.id = e.criado_por"))

(defn criar!
  "Insere a encomenda validada; devolve o id."
  [db {:keys [cliente telefone email descricao valor sinal retirada observacao]} usuario-id]
  (:id (pg/consultar-um db (str "INSERT INTO encomendas (cliente, telefone, email, descricao, valor, sinal,"
                                " retirada_em, observacao, criado_por) VALUES (?, ?, ?, ?, CAST(? AS numeric),"
                                " CAST(? AS numeric), CAST(? AS timestamp) AT TIME ZONE " fuso ", ?, ?) RETURNING id")
                        [cliente telefone email descricao valor sinal retirada observacao usuario-id])))

(defn buscar
  [db id]
  (pg/consultar-um db (str colunas " WHERE e.id = ?") [id]))

(defn abertas
  "Encomendas ainda não entregues nem canceladas (inclusive atrasadas)."
  [db]
  (pg/consultar db (str colunas " WHERE e.status NOT IN ('ENTREGUE', 'CANCELADA') ORDER BY e.retirada_em") []))

(defn por-status
  "Últimas 100 encomendas no `status`."
  [db status]
  (pg/consultar db (str colunas " WHERE e.status = ? ORDER BY e.retirada_em DESC LIMIT 100") [status]))

(defn contagem-por-status
  [db]
  (pg/consultar db "SELECT status, COUNT(*) AS n FROM encomendas GROUP BY status" []))

(defn do-dia
  "Encomendas abertas com retirada no dia local `dia` (AAAA-MM-DD)."
  [db dia]
  (pg/consultar db (str colunas " WHERE e.status NOT IN ('ENTREGUE', 'CANCELADA')"
                        " AND (e.retirada_em AT TIME ZONE " fuso ")::date = CAST(? AS date)"
                        " ORDER BY e.retirada_em")
                [dia]))

(defn mudar-status!
  "Controle otimista como nos pedidos; chama (efeito tx) se mudou."
  [db id de para efeito]
  (pg/transacao
   db
   (fn [tx]
     (let [mudou (= 1 (pg/executar! tx "UPDATE encomendas SET status = ? WHERE id = ? AND status = ?" [para id de]))]
       (when mudou (efeito tx))
       mudou))))

(defn para-lembrar
  "Encomendas abertas com e-mail, retirada nas próximas 24 h e sem lembrete."
  [db]
  (pg/consultar db (str colunas " WHERE e.status IN ('AGENDADA', 'EM_PRODUCAO', 'PRONTA') AND e.email IS NOT NULL"
                        " AND e.lembrete_em IS NULL AND e.retirada_em > now()"
                        " AND e.retirada_em <= now() + interval '24 hours' ORDER BY e.retirada_em")
                []))

(defn marcar-lembrete!
  [db id]
  (pg/executar! db "UPDATE encomendas SET lembrete_em = now() WHERE id = ?" [id]))
