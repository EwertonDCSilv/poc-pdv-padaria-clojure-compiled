;; padaria.controller.caixa — PDV do balcão: abertura, vendas, PIX, sangria,
;; suprimento e fechamento do caixa (HTTP). As regras e as transações ficam em
;; padaria.services.caixa e padaria.services.vendas.
;;
;; O PDV trabalha num terminal (caixa físico) de uma loja, guardado na sessão.
;; Com um único terminal ativo na rede, ele é escolhido sozinho; com vários, a
;; pessoa escolhe em /caixa/terminal. Cada terminal tem o próprio caixa.
(ns padaria.controller.caixa
  (:require [clojure.string :as str]
            [padaria.controller.produtos :refer [id-param]]
            [padaria.controller.usuarios :as usuarios]
            [padaria.util.dinheiro :as d]
            [padaria.util.documentos :as documentos]
            [padaria.http.response :as resp]
            [padaria.model.promocao :as promocao]
            [padaria.model.venda :as venda]
            [padaria.util.pix :as pix]
            [padaria.util.qrcode :as qrcode]
            [padaria.repository.caixa :as repo]
            [padaria.repository.lojas :as lojas]
            [padaria.repository.produtos :as produtos]
            [padaria.repository.promocoes :as promocoes]
            [padaria.repository.usuarios :as repo-usuarios]
            [padaria.repository.vendas :as vendas]
            [padaria.services.caixa :as servico]
            [padaria.services.vendas :as servico-vendas]
            [padaria.view.caixa :as view]
            [padaria.view.produtos :as view-produtos]))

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

(defn- formas-tela [] (mapv (fn [[v r]] {:valor v :rotulo r}) venda/formas))

(def ^:private conferencia servico/conferencia)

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
                                    :agora (servico-vendas/agora)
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
         (if (= :ja-aberto (servico/abrir! (:db req) (:usuario req) t fundo))
           (resp/redirecionar "/caixa?msg=ja-aberto")
           (resp/redirecionar "/caixa?msg=aberto")))))))

(defn vender
  "POST /caixa/vendas — campos q_<id>, desconto, forma e recebido."
  [req]
  (let [t (terminal-da-sessao req)
        r (if t (servico-vendas/vender! (:db req) (:usuario req) (:id t) (:form req)) :sem-caixa)]
    (cond
      (= :sem-caixa r) (resp/redirecionar "/caixa?msg=sem-caixa")
      (:id r) (resp/redirecionar (str "/caixa/vendas/" (:id r) "?msg=registrada"))
      :else (if-let [c (aberto req)]
              (pagina-pdv req 422 c {:erros (:erros r) :campos (:form req)})
              (resp/redirecionar "/caixa?msg=sem-caixa")))))

(defn- com-venda
  [req f]
  (if-let [v (some->> (id-param req) (vendas/buscar (:db req)))]
    (f v)
    (resp/pagina req 404 "nao-encontrado" {} #(view-produtos/nao-encontrado (:usuario req)))))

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
                                              :pode_cancelar (servico-vendas/pode-cancelar? (:usuario req) v)}
                                             req)]
                     (resp/pagina req 200 "venda" dados #(view/venda (:usuario req) dados))))))

(defn confirmar-pix
  "POST /caixa/vendas/:id/pix — o atendente viu o PIX cair na conta."
  [req]
  (com-venda req (fn [v]
                   (let [ok (servico-vendas/confirmar-pix! (:db req) (:usuario req) v)]
                     (resp/redirecionar (str "/caixa/vendas/" (:id v) "?msg=" (if ok "pix-confirmado" "conflito")))))))

(defn cancelar
  "POST /caixa/vendas/:id/cancelar (motivo) — devolve o estoque."
  [req]
  (com-venda
   req
   (fn [v]
     (let [motivo (let [m (str/trim (str (get-in req [:form :motivo])))] (if (str/blank? m) "cancelada no balcão" m))]
       (case (servico-vendas/cancelar! (:db req) (:usuario req) v motivo)
         :proibido (resp/pagina req 403 "proibido" {} #(view-produtos/proibido (:usuario req)))
         :cancelada (resp/redirecionar (str "/caixa/vendas/" (:id v) "?msg=cancelada"))
         (resp/redirecionar (str "/caixa/vendas/" (:id v) "?msg=conflito")))))))

(defn lancar
  "POST /caixa/movimentos (tipo sangria|suprimento, valor, motivo)."
  [req]
  (let [{:keys [tipo valor motivo]} (:form req)
        valor (d/normalizar valor)
        motivo (str/trim (str motivo))
        c (aberto req)]
    (cond
      (nil? c) (resp/redirecionar "/caixa?msg=sem-caixa")
      (or (not (contains? servico/tipos-movimento tipo)) (nil? valor) (not (d/positivo? valor)) (str/blank? motivo))
      (resp/redirecionar "/caixa?msg=movimento-invalido")
      :else (let [ok (servico/lancar! (:db req) (:usuario req) (:id c) {:tipo tipo :valor valor :motivo motivo})]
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

(defn fechar
  "POST /caixa/fechar (contado, observacao)."
  [req]
  (let [contado (d/normalizar (get-in req [:form :contado]))
        observacao (str/trim (str (get-in req [:form :observacao])))
        t (terminal-da-sessao req)]
    (cond
      (nil? contado) (resp/redirecionar "/caixa/fechamento?msg=contado-invalido")
      (nil? t) (resp/redirecionar "/caixa")
      :else
      (let [r (servico/fechar! (:db req) (:usuario req) (:id t) contado observacao
                               (:gerente-email (:config req)))]
        (case r
          :sem-caixa (resp/redirecionar "/caixa")
          :pix-pendente (resp/redirecionar "/caixa/fechamento?msg=pix-pendente")
          (resp/redirecionar (str "/caixa/" (:id r) "?msg=fechado")))))))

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
