;; padaria.repository.pedidos — persistência dos pedidos do iFood.
;;
;; A gravação é transacional e idempotente: ifood_id é UNIQUE e o INSERT usa
;; ON CONFLICT DO NOTHING, então reprocessar uma mensagem (entrega
;; at-least-once do Kafka) não duplica pedido nem baixa estoque duas vezes.
(ns padaria.repository.pedidos
  (:require [padaria.db.postgres :as pg]
            [padaria.repository.estoque :as estoque]))

(def ^:private colunas
  (str "SELECT id, ifood_id, codigo, cliente, endereco, subtotal::text AS subtotal,"
       " taxa_entrega::text AS taxa_entrega, total::text AS total, status,"
       " to_char(recebido_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS recebido_em,"
       " kafka_particao, kafka_offset FROM pedidos"))

(defn- inserir-cabecalho!
  "Insere o pedido na Matriz (a loja ligada ao iFood); devolve {:id
  :loja_id}, ou nil se o ifood_id já existia."
  [db p origem]
  (pg/consultar-um
   db
   (str "INSERT INTO pedidos (ifood_id, codigo, cliente, endereco, subtotal, taxa_entrega,"
        " total, criado_no_ifood, kafka_particao, kafka_offset, loja_id)"
        " VALUES (?, ?, ?, ?, CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric),"
        " CAST(? AS timestamptz), CAST(? AS integer), ?, (SELECT min(id) FROM lojas))"
        " ON CONFLICT (ifood_id) DO NOTHING RETURNING id, loja_id")
   [(:ifood-id p) (:codigo p) (:cliente p) (:endereco p) (:subtotal p) (:taxa-entrega p)
    (:total p) (:criado-no-ifood p) (:particao origem) (:offset origem)]))

(defn referencia [id] (str "pedido:" id))

(defn- inserir-item!
  "Grava o item e baixa o estoque do produto correspondente, se existir, pelo
  livro de estoque da loja do pedido (sem deixar o saldo negativo: o pedido
  já foi aceito)."
  [db {pedido-id :id loja-id :loja_id} {:keys [produto-id nome quantidade preco-unitario]}]
  (let [produto (when produto-id
                  (:id (pg/consultar-um db "SELECT id FROM produtos WHERE id = ?" [produto-id])))]
    (pg/executar! db (str "INSERT INTO pedido_itens (pedido_id, produto_id, nome, quantidade, preco_unitario)"
                          " VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS numeric))")
                  [pedido-id produto nome quantidade preco-unitario])
    (when produto
      (estoque/baixar-ate-zero! db {:produto-id produto :loja-id loja-id :quantidade quantidade :tipo "pedido"
                                    :referencia (referencia pedido-id) :motivo "pedido iFood"}))))

(defn registrar!
  "Grava o pedido com itens e baixa de estoque numa transação. `origem` é
  {:particao :offset} do registro Kafka. Devolve o id, ou nil se duplicado."
  [db pedido origem]
  (pg/transacao
   db
   (fn [tx]
     (when-let [cabecalho (inserir-cabecalho! tx pedido origem)]
       (doseq [it (sort-by :produto-id (:itens pedido))]
         (inserir-item! tx cabecalho it))
       (:id cabecalho)))))

(defn listar
  "Pedidos mais recentes primeiro; `status` vazio lista todos (até 100)."
  [db status]
  (if (seq status)
    (pg/consultar db (str colunas " WHERE status = ? ORDER BY recebido_em DESC, id DESC LIMIT 100") [status])
    (pg/consultar db (str colunas " ORDER BY recebido_em DESC, id DESC LIMIT 100") [])))

(defn buscar
  "Pedido `id` com :itens, ou nil."
  [db id]
  (when-let [p (pg/consultar-um db (str colunas " WHERE id = ?") [id])]
    (assoc p :itens (pg/consultar db (str "SELECT produto_id, nome, quantidade,"
                                          " preco_unitario::text AS preco_unitario,"
                                          " (quantidade * preco_unitario)::text AS total"
                                          " FROM pedido_itens WHERE pedido_id = ? ORDER BY id")
                                  [id]))))

(defn mudar-status!
  "Muda o status de `de` para `para` só se o pedido ainda está em `de`
  (controle otimista). Cancelamento devolve ao estoque exatamente o que o
  pedido baixou (livro de estoque). Se mudou, chama (efeito tx) na mesma
  transação (outbox, auditoria) e devolve true."
  [db id de para usuario-id efeito]
  (pg/transacao
   db
   (fn [tx]
     (let [mudou (= 1 (pg/executar! tx "UPDATE pedidos SET status = ? WHERE id = ? AND status = ?"
                                    [para id de]))]
       (when (and mudou (= para "CANCELADO"))
         (estoque/estornar! tx (referencia id) "cancelamento" usuario-id (str "pedido iFood #" id " cancelado")))
       (when mudou
         (efeito tx))
       mudou))))

(defn contagem-por-status
  [db]
  (pg/consultar db "SELECT status, COUNT(*) AS n FROM pedidos GROUP BY status ORDER BY status" []))
