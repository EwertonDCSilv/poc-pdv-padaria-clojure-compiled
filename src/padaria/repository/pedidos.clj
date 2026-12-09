;; padaria.repository.pedidos — persistência dos pedidos do iFood.
;;
;; A gravação é transacional e idempotente: ifood_id é UNIQUE e o INSERT usa
;; ON CONFLICT DO NOTHING, então reprocessar uma mensagem (entrega
;; at-least-once do Kafka) não duplica pedido nem baixa estoque duas vezes.
(ns padaria.repository.pedidos
  (:require [padaria.db.postgres :as pg]))

(def ^:private colunas
  (str "SELECT id, ifood_id, codigo, cliente, endereco, subtotal::text AS subtotal,"
       " taxa_entrega::text AS taxa_entrega, total::text AS total, status,"
       " to_char(recebido_em AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') AS recebido_em,"
       " kafka_particao, kafka_offset FROM pedidos"))

(defn- inserir-cabecalho!
  "Insere o pedido; devolve o id novo, ou nil se o ifood_id já existia."
  [db p origem]
  (:id (pg/consultar-um
        db
        (str "INSERT INTO pedidos (ifood_id, codigo, cliente, endereco, subtotal, taxa_entrega,"
             " total, criado_no_ifood, kafka_particao, kafka_offset)"
             " VALUES (?, ?, ?, ?, CAST(? AS numeric), CAST(? AS numeric), CAST(? AS numeric),"
             " CAST(? AS timestamptz), CAST(? AS integer), ?)"
             " ON CONFLICT (ifood_id) DO NOTHING RETURNING id")
        [(:ifood-id p) (:codigo p) (:cliente p) (:endereco p) (:subtotal p) (:taxa-entrega p)
         (:total p) (:criado-no-ifood p) (:particao origem) (:offset origem)])))

(defn- inserir-item!
  "Grava o item e baixa o estoque do produto correspondente, se existir."
  [db pedido-id {:keys [produto-id nome quantidade preco-unitario]}]
  (let [produto (when produto-id
                  (:id (pg/consultar-um db "SELECT id FROM produtos WHERE id = ?" [produto-id])))]
    (pg/executar! db (str "INSERT INTO pedido_itens (pedido_id, produto_id, nome, quantidade, preco_unitario)"
                          " VALUES (?, ?, ?, CAST(? AS integer), CAST(? AS numeric))")
                  [pedido-id produto nome quantidade preco-unitario])
    (when produto
      (pg/executar! db "UPDATE produtos SET estoque = GREATEST(estoque - CAST(? AS integer), 0) WHERE id = ?"
                    [quantidade produto]))))

(defn registrar!
  "Grava o pedido com itens e baixa de estoque numa transação. `origem` é
  {:particao :offset} do registro Kafka. Devolve o id, ou nil se duplicado."
  [db pedido origem]
  (pg/transacao
   db
   (fn [tx]
     (when-let [id (inserir-cabecalho! tx pedido origem)]
       (doseq [it (:itens pedido)]
         (inserir-item! tx id it))
       id))))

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

(defn- devolver-estoque!
  [db id]
  (pg/executar! db (str "UPDATE produtos p SET estoque = p.estoque + i.quantidade"
                        " FROM pedido_itens i WHERE i.pedido_id = ? AND i.produto_id = p.id")
                [id]))

(defn mudar-status!
  "Muda o status de `de` para `para` só se o pedido ainda está em `de`
  (controle otimista). Cancelamento devolve o estoque. Devolve true se mudou."
  [db id de para]
  (pg/transacao
   db
   (fn [tx]
     (let [mudou (= 1 (pg/executar! tx "UPDATE pedidos SET status = ? WHERE id = ? AND status = ?"
                                    [para id de]))]
       (when (and mudou (= para "CANCELADO"))
         (devolver-estoque! tx id))
       mudou))))

(defn contagem-por-status
  [db]
  (pg/consultar db "SELECT status, COUNT(*) AS n FROM pedidos GROUP BY status ORDER BY status" []))
