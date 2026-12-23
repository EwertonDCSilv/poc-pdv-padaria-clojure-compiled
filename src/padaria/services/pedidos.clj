;; padaria.services.pedidos — status dos pedidos do iFood e simulação.
;;
;; A mudança de status grava no banco, na mesma transação, o evento para o
;; Kafka (padaria.pedidos.status) na outbox e a auditoria; o padaria-tarefas
;; entrega o evento. Kafka fora do ar não perde a mudança.
(ns padaria.services.pedidos
  (:require [padaria.infra.eventos :as eventos]
            [padaria.model.pedido :as pedido]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.lojas :as lojas]
            [padaria.repository.outbox :as outbox]
            [padaria.repository.pedidos :as repo]
            [padaria.repository.produtos :as produtos]
            [padaria.services.ifood :as ifood]))

(defn mudar-status!
  "Aplica a `acao` ao pedido `p` partindo do status `atual` (controle
  otimista); cancelar devolve o estoque. Devolve true se mudou."
  [db usuario p atual acao]
  (let [novo (pedido/transicao atual acao)
        efeito (fn [tx]
                 (outbox/kafka! tx ifood/topico-status (:ifood_id p) (ifood/evento-status (:ifood_id p) novo))
                 (aud/registrar! tx usuario "pedido.status" "pedido" (:id p)
                                 (str "#" (:codigo p) ": " atual " -> " novo)))]
    (boolean (and novo (repo/mudar-status! db (:id p) atual novo (:id usuario) efeito)))))

(defn simular!
  "Publica no tópico ifood.pedidos um pedido de teste com produtos que têm
  estoque na Matriz (a loja ligada ao iFood). Devolve :publicado,
  :sem-kafka ou :sem-produtos."
  [db ev]
  (let [catalogo (filterv #(pos? (:estoque %)) (produtos/listar db (lojas/matriz-id db) ""))]
    (if (empty? catalogo)
      :sem-produtos
      (let [[chave valor] (ifood/chave-e-json (ifood/evento-simulado catalogo))]
        (if (:erro (eventos/tentar-publicar! ev ifood/topico-pedidos chave valor))
          :sem-kafka
          :publicado)))))
