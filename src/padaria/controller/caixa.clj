;; padaria.controller.caixa — PDV do balcão: abertura, vendas, PIX, sangria,
;; suprimento e fechamento do caixa.
;;
;; Cada operação grava os dados, o evento Kafka (outbox) e a auditoria numa
;; única transação; o binário padaria-tarefas entrega os eventos depois.
;; Venda PAGA só pode ser cancelada por admin; PIX pendente, por quem vendeu.
;;
;; O PDV trabalha num terminal (caixa físico) de uma loja, guardado na sessão.
;; Com um único terminal ativo na rede, ele é escolhido sozinho; com vários, a
;; pessoa escolhe em /caixa/terminal. Cada terminal tem o próprio caixa.
(ns padaria.controller.caixa
  (:require [clojure.string :as str]
            [padaria.controller.produtos :refer [id-param]]
            [padaria.controller.usuarios :as usuarios]
            [padaria.db.postgres :as pg]
            [padaria.dinheiro :as d]
            [padaria.documentos :as documentos]
            [padaria.formato :as formato]
            [padaria.http.response :as resp]
            [padaria.json :as json]
            [padaria.model.promocao :as promocao]
            [padaria.model.usuario :as usuario]
            [padaria.model.venda :as venda]
            [padaria.pix :as pix]
            [padaria.qrcode :as qrcode]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.caixa :as repo]
            [padaria.repository.lojas :as lojas]
            [padaria.repository.outbox :as outbox]
            [padaria.repository.produtos :as produtos]
            [padaria.repository.promocoes :as promocoes]
            [padaria.repository.usuarios :as repo-usuarios]
            [padaria.repository.vendas :as vendas]
            [padaria.view.caixa :as view]
            [padaria.view.produtos :as view-produtos]))

(def topico-vendas "padaria.vendas")

(def mensagens
  {"aberto" "Caixa aberto. Boas vendas!"
   "registrada" "Venda registrada."
   "pix-confirmado" "Pagamento PIX confirmado."
   "cancelada" "Venda cancelada e estoque devolvido."
   "sangria" "Sangria registrada."
   "suprimento" "Suprimento registrado."
   "fechado" "Caixa fechado. O resumo vai por e-mail para o gerente."
   "terminal" "Terminal escolhido."
   "ja-aberto" "Este terminal já tem um caixa aberto."
   "terminal-invalido" "Escolha um terminal ativo."
   "sem-caixa" "Abra o caixa antes de vender."
   "conflito" "A venda mudou enquanto você agia; confira e tente de novo."
   "movimento-invalido" "Sangria/suprimento: informe um valor maior que zero e o motivo."
   "pix-pendente" "Há vendas PIX pendentes: confirme ou cancele antes de fechar."
   "fundo-invalido" "Fundo de troco inválido: use números, como 100,00."
   "contado-invalido" "Informe o dinheiro contado na gaveta, como 150,00."})

(def ^:private alertas
  #{"ja-aberto" "terminal-invalido" "sem-caixa" "conflito" "movimento-invalido" "pix-pendente" "fundo-invalido" "contado-invalido"})

(defn- com-mensagem
  [dados req]
  (let [m (get-in req [:query :msg])]
    (assoc dados :msg m :mensagem (get mensagens m) :alerta (contains? alertas m))))

(defn- uid [req] (:id (:usuario req)))

(defn- formas-tela [] (mapv (fn [[v r]] {:valor v :rotulo r}) venda/formas))

(defn- conferencia
  [db caixa contado]
  (venda/fechamento {:fundo (:fundo_troco caixa) :totais (repo/totais-por-forma db (:id caixa))
                     :movimentos (repo/movimentos db (:id caixa)) :contado contado}))

(defn- evento-venda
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

;; ------------------------------------------------------------ terminal

(defn- token [req] (get-in req [:cookies usuarios/cookie-sessao]))

(defn- terminal-da-sessao
  "Terminal do PDV desta sessão ({:id :nome :loja_id :loja}), ou nil. Sem
  escolha e com um único terminal ativo na rede, escolhe-o e grava na sessão."
  [req]
  (let [u (:usuario req)]
    (if (:terminal_id u)
      {:id (:terminal_id u) :nome (:terminal u) :loja_id (:loja_id u) :loja (:loja u)}
      (let [ativos (lojas/terminais-ativos (:db req))]
        (when (= 1 (count ativos))
          (let [t (first ativos)]
            (repo-usuarios/escolher-terminal! (:db req) (token req) (:id t))
            (select-keys t [:id :nome :loja_id :loja])))))))

(defn- com-terminal
  "Chama (f terminal) ou leva à escolha do terminal."
  [req f]
  (if-let [t (terminal-da-sessao req)]
    (f t)
    (resp/redirecionar "/caixa/terminal")))

(defn- aberto
  "Caixa aberto no terminal da sessão, ou nil."
  [req]
  (when-let [t (terminal-da-sessao req)]
    (repo/aberto (:db req) (:id t))))

(defn terminais
  "GET /caixa/terminal — escolha do terminal deste PDV."
  [req]
  (let [dados (com-mensagem {:terminais (lojas/terminais-ativos (:db req))
                             :atual (:terminal_id (:usuario req))}
                            req)]
    (resp/pagina req 200 "caixa-terminal" dados #(view/terminais (:usuario req) dados))))

(defn escolher-terminal
  "POST /caixa/terminal (terminal_id) — grava o terminal na sessão."
  [req]
  (let [id (some->> (get-in req [:form :terminal_id]) str (re-matches #"\d{1,18}") Long/parseLong)
        t (when id (lojas/terminal (:db req) id))]
    (if (and t (:ativo t))
      (do (repo-usuarios/escolher-terminal! (:db req) (token req) (:id t))
          (resp/redirecionar "/caixa?msg=terminal"))
      (resp/redirecionar "/caixa/terminal?msg=terminal-invalido"))))

;; ------------------------------------------------------------ promoções

(defn- agora [] {:dia (formato/hoje) :hora (formato/hora-local)})

(defn- promocoes-pdv
  "Promoções ativas com a regra em texto, para o PDV e a prévia no React."
  [db]
  (mapv #(assoc % :regra (promocao/descrever %)) (promocoes/ativas db)))

;; ------------------------------------------------------------ páginas

(defn- pagina-pdv
  [req status caixa extra]
  (let [db (:db req)
        dados (com-mensagem (merge {:caixa caixa
                                    :produtos (produtos/listar db (:loja_id caixa) "")
                                    :promocoes (promocoes-pdv db)
                                    :agora (agora)
                                    :formas (formas-tela)
                                    :conferencia (conferencia db caixa nil)
                                    :movimentos (repo/movimentos db (:id caixa))
                                    :vendas (vendas/recentes db (:id caixa) 8)
                                    :campos {} :erros {}}
                                   extra)
                            req)]
    (resp/pagina req status "caixa" dados #(view/pdv (:usuario req) dados))))

(defn index
  "GET /caixa — PDV quando o terminal tem caixa aberto; senão, abertura e
  histórico da loja."
  [req]
  (com-terminal
   req
   (fn [t]
     (if-let [c (repo/aberto (:db req) (:id t))]
       (pagina-pdv req 200 c {})
       (let [dados (com-mensagem {:terminal t :historico (repo/historico (:db req) (:loja_id t) 10)} req)]
         (resp/pagina req 200 "caixa-fechado" dados #(view/fechado (:usuario req) dados)))))))

(defn abrir
  "POST /caixa/abrir (fundo) — abre o caixa do terminal da sessão."
  [req]
  (com-terminal
   req
   (fn [t]
     (let [texto (str/trim (str (get-in req [:form :fundo])))
           fundo (if (str/blank? texto) d/zero (d/normalizar texto))]
       (if (nil? fundo)
         (resp/redirecionar "/caixa?msg=fundo-invalido")
         (try
           (pg/transacao (:db req)
                         (fn [tx]
                           (let [id (repo/abrir! tx (:id t) (uid req) fundo)]
                             (aud/registrar! tx (:usuario req) "caixa.abrir" "caixa" id
                                             (str (:loja t) " · " (:nome t) " · fundo de troco " fundo)))))
           (resp/redirecionar "/caixa?msg=aberto")
           (catch Exception e
             (if (pg/violacao-unicidade? e)
               (resp/redirecionar "/caixa?msg=ja-aberto")
               (throw e)))))))))

(defn- registrar-venda!
  "Grava a venda, o evento e a auditoria; devolve o id."
  [req caixa v]
  (pg/transacao (:db req)
                (fn [tx]
                  (let [id (vendas/registrar! tx caixa (uid req) v #(pix/txid "PDV" %))
                        v (assoc v :loja_id (:loja_id caixa))]
                    (outbox/kafka! tx topico-vendas (str id) (evento-venda "VENDA_REGISTRADA" id v))
                    (aud/registrar! tx (:usuario req) "venda.registrar" "venda" id
                                    (str (get venda/nomes-formas (:forma v)) " " (:total v) " (" (:status v) ")"))
                    id))))

(defn vender
  "POST /caixa/vendas — campos q_<id>, desconto, forma e recebido."
  [req]
  (try
    (pg/transacao
     (:db req)
     (fn [tx]
       (let [req (assoc req :db tx)
             form (:form req)]
         (if-let [c (aberto req)]
           (let [ids (keys (venda/quantidades form))
                 catalogo (into {} (map (juxt :id identity) (produtos/buscar-ids tx (:loja_id c) ids)))
                 r (venda/montar form catalogo (assoc (agora) :promocoes (promocoes/ativas tx)))]
             (if-let [v (:venda r)]
               (resp/redirecionar (str "/caixa/vendas/" (registrar-venda! req c v) "?msg=registrada"))
               (pagina-pdv req 422 c {:erros (:erros r) :campos form})))
           (resp/redirecionar "/caixa?msg=sem-caixa")))))
    (catch Exception e
      ;; Só trata depois do rollback: uma baixa recusada não pode deixar
      ;; venda, itens ou movimentos parciais na transação externa.
      (if (= :estoque-insuficiente (:kind (ex-data e)))
        (pagina-pdv req 422 (aberto req)
                    {:erros {:itens (str (ex-message e) " (restam " (:saldo (ex-data e)) ").")}
                     :campos (:form req)})
        (throw e)))))

(defn- com-venda
  [req f]
  (if-let [v (some->> (id-param req) (vendas/buscar (:db req)))]
    (f v)
    (resp/pagina req 404 "nao-encontrado" {} #(view-produtos/nao-encontrado (:usuario req)))))

(defn- pode-cancelar?
  [usuario v]
  (case (:status v)
    "PENDENTE" true
    "PAGA" (usuario/admin? usuario)
    false))

(defn- cobranca-pix
  "Payload \"copia e cola\" e QR Code de uma venda PIX pendente."
  [req v]
  (when (= "PENDENTE" (:status v))
    (let [cfg (:config req)
          copia (pix/payload {:chave (:pix-chave cfg) :nome (:pix-nome cfg) :cidade (:pix-cidade cfg)
                              :valor (:total v) :txid (:pix_txid v)})]
      {:copia_e_cola copia :qr (qrcode/gerar copia) :recebedor (:pix-nome cfg) :chave (:pix-chave cfg)})))

(defn mostrar-venda
  "GET /caixa/vendas/:id — cupom da venda e, se PIX pendente, a cobrança."
  [req]
  (com-venda req (fn [v]
                   (let [dados (com-mensagem {:venda (-> v
                                                         (assoc :forma_nome (get venda/nomes-formas (:forma v))
                                                                :cpf_nota (documentos/mascarar-cpf (:cpf v)))
                                                         (dissoc :cpf))
                                              :pix (cobranca-pix req v)
                                              :pode_cancelar (pode-cancelar? (:usuario req) v)}
                                             req)]
                     (resp/pagina req 200 "venda" dados #(view/venda (:usuario req) dados))))))

(defn confirmar-pix
  "POST /caixa/vendas/:id/pix — o atendente viu o PIX cair na conta."
  [req]
  (com-venda req (fn [v]
                   (let [ok (pg/transacao (:db req)
                                          (fn [tx]
                                            (when (and (repo/travar-aberto! tx (:caixa_id v))
                                                       (vendas/confirmar-pix! tx (:id v)))
                                              (outbox/kafka! tx topico-vendas (str (:id v))
                                                             (evento-venda "VENDA_PAGA" (:id v) (assoc v :status "PAGA")))
                                              (aud/registrar! tx (:usuario req) "venda.pix" "venda" (:id v) (str "PIX " (:total v)))
                                              true)))]
                     (resp/redirecionar (str "/caixa/vendas/" (:id v) "?msg=" (if ok "pix-confirmado" "conflito")))))))

(defn cancelar
  "POST /caixa/vendas/:id/cancelar (motivo) — devolve o estoque."
  [req]
  (com-venda
   req
   (fn [v]
     (cond
       (= "CANCELADA" (:status v)) (resp/redirecionar (str "/caixa/vendas/" (:id v) "?msg=conflito"))
       (not (pode-cancelar? (:usuario req) v)) (resp/pagina req 403 "proibido" {} #(view-produtos/proibido (:usuario req)))
       :else
       (let [motivo (let [m (str/trim (str (get-in req [:form :motivo])))] (if (str/blank? m) "cancelada no balcão" m))
             ok (pg/transacao (:db req)
                              (fn [tx]
                                (repo/travar-aberto! tx (:caixa_id v))
                                (when (vendas/cancelar! tx (:id v) (uid req) motivo (:status v))
                                  (outbox/kafka! tx topico-vendas (str (:id v))
                                                 (evento-venda "VENDA_CANCELADA" (:id v) (assoc v :status "CANCELADA")))
                                  (aud/registrar! tx (:usuario req) "venda.cancelar" "venda" (:id v)
                                                  (str (:total v) " — " motivo))
                                  true)))]
         (resp/redirecionar (str "/caixa/vendas/" (:id v) "?msg=" (if ok "cancelada" "conflito"))))))))

(defn lancar
  "POST /caixa/movimentos (tipo sangria|suprimento, valor, motivo)."
  [req]
  (let [{:keys [tipo valor motivo]} (:form req)
        valor (d/normalizar valor)
        motivo (str/trim (str motivo))
        c (aberto req)]
    (cond
      (nil? c) (resp/redirecionar "/caixa?msg=sem-caixa")
      (or (not (contains? #{"sangria" "suprimento"} tipo)) (nil? valor) (not (d/positivo? valor)) (str/blank? motivo))
      (resp/redirecionar "/caixa?msg=movimento-invalido")
      :else (let [ok (pg/transacao
                      (:db req)
                      (fn [tx]
                        (when (repo/travar-aberto! tx (:id c))
                          (let [id (repo/lancar! tx (:id c) {:tipo tipo :valor valor :motivo motivo} (uid req))]
                            (aud/registrar! tx (:usuario req) (str "caixa." tipo) "caixa" (:id c)
                                            (str valor " — " motivo " (lançamento " id ")"))
                            true))))]
              (resp/redirecionar (str "/caixa?msg=" (if ok tipo "sem-caixa")))))))

(defn fechamento
  "GET /caixa/fechamento — conferência antes de fechar."
  [req]
  (if-let [c (aberto req)]
    (let [db (:db req)
          dados (com-mensagem {:caixa c :conferencia (conferencia db c nil)
                               :pendentes_pix (repo/pendentes-pix db (:id c))
                               :movimentos (repo/movimentos db (:id c))}
                              req)]
      (resp/pagina req 200 "caixa-fechamento" dados #(view/fechamento (:usuario req) dados)))
    (resp/redirecionar "/caixa")))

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

(defn fechar
  "POST /caixa/fechar (contado, observacao)."
  [req]
  (let [db (:db req)
        contado (d/normalizar (get-in req [:form :contado]))
        observacao (str/trim (str (get-in req [:form :observacao])))]
    (if (nil? contado)
      (resp/redirecionar "/caixa/fechamento?msg=contado-invalido")
      (pg/transacao
       db
       (fn [tx]
         (if-let [c (aberto (assoc req :db tx))]
           (if (pos? (repo/pendentes-pix tx (:id c)))
             (resp/redirecionar "/caixa/fechamento?msg=pix-pendente")
             (let [conf (conferencia tx c contado)]
               (when (repo/fechar! tx (:id c) (uid req)
                                 {:esperado (:esperado_dinheiro conf) :contado contado :observacao observacao})
                 (outbox/email! tx (:gerente-email (:config req))
                                (str "Fechamento do caixa #" (:id c) " · " (:loja c) " · " (:terminal c))
                                (email-fechamento c conf (:usuario req)))
                 (aud/registrar! tx (:usuario req) "caixa.fechar" "caixa" (:id c)
                                 (str "esperado " (:esperado_dinheiro conf) ", contado " contado
                                      ", diferença " (:diferenca conf))))
               (resp/redirecionar (str "/caixa/" (:id c) "?msg=fechado"))))
           (resp/redirecionar "/caixa")))))))

(defn resumo
  "GET /caixa/:id — resumo de um caixa (aberto ou fechado)."
  [req]
  (if-let [c (some->> (id-param req) (repo/buscar (:db req)))]
    (let [db (:db req)
          dados (com-mensagem {:caixa c :conferencia (conferencia db c (:contado_dinheiro c))
                               :movimentos (repo/movimentos db (:id c))
                               :vendas (vendas/recentes db (:id c) 200)}
                              req)]
      (resp/pagina req 200 "caixa-resumo" dados #(view/resumo (:usuario req) dados)))
    (resp/pagina req 404 "nao-encontrado" {} #(view-produtos/nao-encontrado (:usuario req)))))
