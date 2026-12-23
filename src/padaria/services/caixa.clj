;; padaria.services.caixa — abertura, sangria, suprimento e fechamento do caixa
;; de um terminal.
;;
;; Cada operação grava os dados e a auditoria (e, no fechamento, o e-mail ao
;; gerente pela outbox) numa única transação. Recebe o terminal já resolvido
;; pela sessão; não conhece a requisição HTTP.
(ns padaria.services.caixa
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]
            [padaria.util.formato :as formato]
            [padaria.model.venda :as venda]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.caixa :as repo]
            [padaria.repository.outbox :as outbox]))

(defn conferencia
  "Conferência da gaveta do `caixa`: fundo, vendas por forma, movimentos e,
  com `contado`, a diferença."
  [db caixa contado]
  (venda/fechamento {:fundo (:fundo_troco caixa) :totais (repo/totais-por-forma db (:id caixa))
                     :movimentos (repo/movimentos db (:id caixa)) :contado contado}))

(defn abrir!
  "Abre o caixa do `terminal` ({:id :nome :loja}) com o `fundo` de troco.
  Devolve {:id id} ou :ja-aberto se o terminal já tem caixa aberto."
  [db usuario terminal fundo]
  (try
    (pg/transacao db
                  (fn [tx]
                    (let [id (repo/abrir! tx (:id terminal) (:id usuario) fundo)]
                      (aud/registrar! tx usuario "caixa.abrir" "caixa" id
                                      (str (:loja terminal) " · " (:nome terminal) " · fundo de troco " fundo))
                      {:id id})))
    (catch Exception e
      (if (pg/violacao-unicidade? e)
        :ja-aberto
        (throw e)))))

(def tipos-movimento #{"sangria" "suprimento"})

(defn lancar!
  "Lança sangria ou suprimento ({:tipo :valor :motivo}, já validados) no
  caixa `caixa-id`, se ele ainda estiver aberto. Devolve true se lançou."
  [db usuario caixa-id {:keys [tipo valor motivo] :as movimento}]
  (pg/transacao
   db
   (fn [tx]
     (when (repo/travar-aberto! tx caixa-id)
       (let [id (repo/lancar! tx caixa-id movimento (:id usuario))]
         (aud/registrar! tx usuario (str "caixa." tipo) "caixa" caixa-id
                         (str valor " — " motivo " (lançamento " id ")"))
         true)))))

(defn- email-fechamento
  "Texto do e-mail de fechamento para o gerente."
  [caixa conf usuario]
  (str/join "\n"
            (concat [(str "Caixa #" (:id caixa) " (" (:loja caixa) " · " (:terminal caixa) ") fechado por "
                          (:nome usuario) ".")
                     (str "Aberto em " (formato/data-hora (:aberto_em caixa)) " por " (:aberto_por caixa) ".")
                     ""
                     (str "Fundo de troco: " (formato/moeda (:fundo conf)))]
                    (map #(str (:rotulo %) ": " (formato/moeda (:total %)) " (" (:n %) " vendas)") (:formas conf))
                    [(str "Suprimentos: " (formato/moeda (:suprimentos conf)))
                     (str "Sangrias: " (formato/moeda (:sangrias conf)))
                     (str "Total vendido: " (formato/moeda (:total_vendas conf)))
                     ""
                     (str "Dinheiro esperado na gaveta: " (formato/moeda (:esperado_dinheiro conf)))
                     (str "Dinheiro contado: " (formato/moeda (:contado_dinheiro conf)))
                     (str "Diferença: " (formato/moeda (:diferenca conf)))])))

(defn fechar!
  "Fecha o caixa aberto no terminal `terminal-id` com o dinheiro `contado`,
  enfileira o resumo para `gerente-email` e audita. Devolve {:id caixa-id},
  :sem-caixa ou :pix-pendente (há PIX a confirmar ou cancelar)."
  [db usuario terminal-id contado observacao gerente-email]
  (pg/transacao
   db
   (fn [tx]
     (if-let [c (repo/aberto tx terminal-id)]
       (if (pos? (repo/pendentes-pix tx (:id c)))
         :pix-pendente
         (let [conf (conferencia tx c contado)]
           (when (repo/fechar! tx (:id c) (:id usuario)
                               {:esperado (:esperado_dinheiro conf) :contado contado :observacao observacao})
             (outbox/email! tx gerente-email
                            (str "Fechamento do caixa #" (:id c) " · " (:loja c) " · " (:terminal c))
                            (email-fechamento c conf usuario))
             (aud/registrar! tx usuario "caixa.fechar" "caixa" (:id c)
                             (str "esperado " (:esperado_dinheiro conf) ", contado " contado
                                  ", diferença " (:diferenca conf))))
           {:id (:id c)}))
       :sem-caixa))))
