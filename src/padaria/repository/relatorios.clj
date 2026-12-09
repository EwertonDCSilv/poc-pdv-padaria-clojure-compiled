;; padaria.repository.relatorios — consultas agregadas para painel e relatórios.
;;
;; Todos os períodos são dias locais de São Paulo [de, ate], inclusive, como
;; texto AAAA-MM-DD. Valores monetários saem como strings decimais.
(ns padaria.repository.relatorios
  (:require [padaria.db.postgres :as pg]))

(def ^:private fuso "'America/Sao_Paulo'")

(defn- no-periodo
  "Condição SQL: a coluna `col` cai entre os dias locais ? e ? (inclusive)."
  [col]
  (str col " >= CAST(? AS date)::timestamp AT TIME ZONE " fuso
       " AND " col " < (CAST(? AS date) + 1)::timestamp AT TIME ZONE " fuso))

(defn balcao
  "{:vendas :faturamento :descontos :canceladas :valor_cancelado} do PDV."
  [db de ate]
  (pg/consultar-um db (str "SELECT COUNT(*) FILTER (WHERE status = 'PAGA') AS vendas,"
                           " COALESCE(SUM(total) FILTER (WHERE status = 'PAGA'), 0)::text AS faturamento,"
                           " COALESCE(SUM(desconto) FILTER (WHERE status = 'PAGA'), 0)::text AS descontos,"
                           " COUNT(*) FILTER (WHERE status = 'CANCELADA') AS canceladas,"
                           " COALESCE(SUM(total) FILTER (WHERE status = 'CANCELADA'), 0)::text AS valor_cancelado"
                           " FROM vendas WHERE " (no-periodo "criado_em"))
                   [de ate]))

(defn por-forma
  [db de ate]
  (pg/consultar db (str "SELECT forma, COUNT(*) AS n, SUM(total)::text AS total FROM vendas"
                        " WHERE status = 'PAGA' AND " (no-periodo "criado_em")
                        " GROUP BY forma ORDER BY SUM(total) DESC")
                [de ate]))

(defn por-hora
  [db de ate]
  (pg/consultar db (str "SELECT CAST(EXTRACT(HOUR FROM criado_em AT TIME ZONE " fuso ") AS integer) AS hora,"
                        " COUNT(*) AS n, SUM(total)::text AS total FROM vendas"
                        " WHERE status = 'PAGA' AND " (no-periodo "criado_em") " GROUP BY 1 ORDER BY 1")
                [de ate]))

(defn- por-dia
  [db tabela coluna-data coluna-valor filtro de ate]
  (pg/consultar db (str "SELECT to_char((" coluna-data " AT TIME ZONE " fuso ")::date, 'YYYY-MM-DD') AS dia,"
                        " COUNT(*) AS n, SUM(" coluna-valor ")::text AS total FROM " tabela
                        " WHERE " filtro " AND " (no-periodo coluna-data) " GROUP BY 1 ORDER BY 1")
                [de ate]))

(defn balcao-por-dia [db de ate] (por-dia db "vendas" "criado_em" "total" "status = 'PAGA'" de ate))

(defn ifood-por-dia [db de ate] (por-dia db "pedidos" "recebido_em" "total" "status <> 'CANCELADO'" de ate))

(defn top-produtos
  "Os `limite` produtos de maior faturamento (balcão + iFood)."
  [db de ate limite]
  (pg/consultar db (str "SELECT nome, SUM(qtd) AS quantidade, SUM(valor)::text AS faturamento FROM ("
                        " SELECT i.nome, i.quantidade AS qtd, i.quantidade * i.preco_unitario AS valor"
                        " FROM venda_itens i JOIN vendas v ON v.id = i.venda_id"
                        " WHERE v.status = 'PAGA' AND " (no-periodo "v.criado_em")
                        " UNION ALL"
                        " SELECT i.nome, i.quantidade, i.quantidade * i.preco_unitario"
                        " FROM pedido_itens i JOIN pedidos p ON p.id = i.pedido_id"
                        " WHERE p.status <> 'CANCELADO' AND " (no-periodo "p.recebido_em")
                        ") t GROUP BY nome ORDER BY SUM(valor) DESC, nome LIMIT CAST(? AS integer)")
                [de ate de ate limite]))

(defn ifood
  [db de ate]
  (pg/consultar-um db (str "SELECT COUNT(*) FILTER (WHERE status <> 'CANCELADO') AS pedidos,"
                           " COALESCE(SUM(total) FILTER (WHERE status <> 'CANCELADO'), 0)::text AS faturamento,"
                           " COUNT(*) FILTER (WHERE status = 'CANCELADO') AS cancelados"
                           " FROM pedidos WHERE " (no-periodo "recebido_em"))
                   [de ate]))

(defn encomendas
  [db de ate]
  (pg/consultar-um db (str "SELECT COUNT(*) FILTER (WHERE status <> 'CANCELADA') AS encomendas,"
                           " COALESCE(SUM(valor) FILTER (WHERE status = 'ENTREGUE'), 0)::text AS entregues,"
                           " COALESCE(SUM(sinal) FILTER (WHERE status <> 'CANCELADA'), 0)::text AS sinais"
                           " FROM encomendas WHERE " (no-periodo "criado_em"))
                   [de ate]))

(defn perdas
  "Unidades perdidas no período e o valor pelo preço atual de venda."
  [db de ate]
  (pg/consultar-um db (str "SELECT COALESCE(SUM(-m.quantidade), 0) AS unidades,"
                           " COALESCE(SUM(-m.quantidade * p.preco), 0)::text AS valor"
                           " FROM movimentos_estoque m JOIN produtos p ON p.id = m.produto_id"
                           " WHERE m.tipo = 'perda' AND " (no-periodo "m.criado_em"))
                   [de ate]))

(defn vendas-detalhadas
  "Uma linha por venda do período, com os itens resumidos (CSV)."
  [db de ate]
  (pg/consultar db (str "SELECT v.id, to_char(v.criado_em AT TIME ZONE " fuso ", 'DD/MM/YYYY HH24:MI') AS data,"
                        " COALESCE(u.nome, '') AS operador, v.forma, v.status, v.subtotal::text AS subtotal,"
                        " v.desconto::text AS desconto, v.total::text AS total,"
                        " string_agg(i.quantidade || 'x ' || i.nome, ', ' ORDER BY i.id) AS itens"
                        " FROM vendas v LEFT JOIN usuarios u ON u.id = v.usuario_id"
                        " JOIN venda_itens i ON i.venda_id = v.id"
                        " WHERE " (no-periodo "v.criado_em") " GROUP BY v.id, u.nome ORDER BY v.id")
                [de ate]))

(defn pedidos-em-andamento
  "Contagem dos pedidos iFood ainda não entregues nem cancelados."
  [db]
  (:n (pg/consultar-um db "SELECT COUNT(*) AS n FROM pedidos WHERE status IN ('RECEBIDO', 'CONFIRMADO', 'DESPACHADO')" [])))
