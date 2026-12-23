;; padaria.services.vendas — venda de balcão, confirmação de PIX e
;; cancelamento.
;;
;; Cada operação grava a venda (com a baixa ou o estorno no livro de estoque
;; da loja do caixa), o evento Kafka pela outbox e a auditoria numa única
;; transação; o padaria-tarefas entrega os eventos depois. Venda PAGA só é
;; cancelada por admin; PIX pendente, por quem estiver no caixa.
(ns padaria.services.vendas
  (:require [padaria.db.postgres :as pg]
            [padaria.util.dinheiro :as d]
            [padaria.util.formato :as formato]
            [padaria.util.json :as json]
            [padaria.model.usuario :as usuario]
            [padaria.model.venda :as venda]
            [padaria.util.pix :as pix]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.caixa :as caixas]
            [padaria.repository.outbox :as outbox]
            [padaria.repository.produtos :as produtos]
            [padaria.repository.promocoes :as promocoes]
            [padaria.repository.vendas :as repo]))

(def topico "padaria.vendas")

(defn agora
  "Dia e hora locais, que decidem as promoções vigentes."
  []
  {:dia (formato/hoje) :hora (formato/hora-local)})

(defn evento
  "JSON do evento de venda para o tópico padaria.vendas. O CPF não sai no
  evento; só a indicação de que houve CPF na nota."
  [tipo id v]
  (json/escrever {:tipo tipo :venda id :loja_id (:loja_id v) :status (:status v) :forma (:forma v)
                  :total (json/decimal (:total v))
                  :desconto_promocoes (json/decimal (or (:desconto_promocoes v) d/zero))
                  :cpf_na_nota (boolean (:cpf v)) :em (formato/agora-iso)
                  :itens (mapv (fn [i] {:produto_id (:produto_id i) :nome (:nome i) :quantidade (:quantidade i)
                                        :preco_unitario (json/decimal (:preco_unitario i))
                                        :desconto (json/decimal (or (:desconto i) d/zero))
                                        :promocao (:promocao i)})
                               (:itens v))}))

(defn- registrar!
  "Grava a venda montada, o evento e a auditoria na transação `tx`."
  [tx usuario caixa v]
  (let [id (repo/registrar! tx caixa (:id usuario) v #(pix/txid "PDV" %))
        v (assoc v :loja_id (:loja_id caixa))]
    (outbox/kafka! tx topico (str id) (evento "VENDA_REGISTRADA" id v))
    (aud/registrar! tx usuario "venda.registrar" "venda" id
                    (str (get venda/nomes-formas (:forma v)) " " (:total v) " (" (:status v) ")"))
    id))

(defn vender!
  "Monta e grava a venda do formulário `form` (q_<id>, desconto, forma,
  recebido, cpf) no caixa aberto do terminal `terminal-id`, com o catálogo e
  o estoque da loja do caixa e as promoções vigentes. Devolve {:id id},
  {:erros e} (venda inválida ou sem estoque, nada gravado) ou :sem-caixa."
  [db usuario terminal-id form]
  (try
    (pg/transacao
     db
     (fn [tx]
       (if-let [c (caixas/aberto tx terminal-id)]
         (let [ids (keys (venda/quantidades form))
               catalogo (into {} (map (juxt :id identity) (produtos/buscar-ids tx (:loja_id c) ids)))
               r (venda/montar form catalogo (assoc (agora) :promocoes (promocoes/ativas tx)))]
           (if-let [v (:venda r)]
             {:id (registrar! tx usuario c v)}
             {:erros (:erros r)}))
         :sem-caixa)))
    (catch Exception e
      ;; Só trata depois do rollback: uma baixa recusada não pode deixar
      ;; venda, itens ou movimentos parciais na transação.
      (if (= :estoque-insuficiente (:kind (ex-data e)))
        {:erros {:itens (str (ex-message e) " (restam " (:saldo (ex-data e)) ").")}}
        (throw e)))))

(defn pode-cancelar?
  "PIX pendente: qualquer pessoa no caixa. Venda paga: só admin."
  [u v]
  (case (:status v)
    "PENDENTE" true
    "PAGA" (usuario/admin? u)
    false))

(defn confirmar-pix!
  "PENDENTE -> PAGA com o caixa da venda aberto. Devolve true se confirmou."
  [db usuario v]
  (boolean
   (pg/transacao db
                 (fn [tx]
                   (when (and (caixas/travar-aberto! tx (:caixa_id v))
                              (repo/confirmar-pix! tx (:id v)))
                     (outbox/kafka! tx topico (str (:id v)) (evento "VENDA_PAGA" (:id v) (assoc v :status "PAGA")))
                     (aud/registrar! tx usuario "venda.pix" "venda" (:id v) (str "PIX " (:total v)))
                     true)))))

(defn cancelar!
  "Cancela a venda `v`, devolvendo o estoque à loja de onde saiu. Devolve
  :cancelada, :proibido (sem permissão) ou :conflito (já cancelada ou mudou
  de status no meio do caminho)."
  [db usuario v motivo]
  (cond
    (= "CANCELADA" (:status v)) :conflito
    (not (pode-cancelar? usuario v)) :proibido
    :else
    (if (pg/transacao db
                      (fn [tx]
                        (caixas/travar-aberto! tx (:caixa_id v))
                        (when (repo/cancelar! tx (:id v) (:id usuario) motivo (:status v))
                          (outbox/kafka! tx topico (str (:id v))
                                         (evento "VENDA_CANCELADA" (:id v) (assoc v :status "CANCELADA")))
                          (aud/registrar! tx usuario "venda.cancelar" "venda" (:id v) (str (:total v) " — " motivo))
                          true)))
      :cancelada
      :conflito)))
