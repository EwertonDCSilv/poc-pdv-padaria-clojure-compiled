;; padaria.view.caixa — páginas HTML (sem JavaScript) do PDV e do caixa.
(ns padaria.view.caixa
  (:require [clojure.string :as str]
            [padaria.model.venda :as venda]
            [padaria.util.qrcode :as qrcode]
            [padaria.view.componentes :as c]
            [padaria.view.layout :refer [h pagina]]))

(defn- conferencia-html
  [conf]
  (c/tabela ["ITEM" "VALOR"]
            (concat [["Fundo de troco" (c/moeda (:fundo conf))]]
                    (map (fn [f] [(str (h (:rotulo f)) " (" (:n f) ")") (c/moeda (:total f))]) (:formas conf))
                    [["Suprimentos" (c/moeda (:suprimentos conf))]
                     ["Sangrias" (str "− " (c/moeda (:sangrias conf)))]
                     ["<strong>Dinheiro esperado na gaveta</strong>" (str "<strong>" (c/moeda (:esperado_dinheiro conf)) "</strong>")]]
                    (when (:contado_dinheiro conf)
                      [["Dinheiro contado" (c/moeda (:contado_dinheiro conf))]
                       ["Diferença" (c/moeda (:diferenca conf))]]))))

(defn- vendas-html
  [vendas]
  (c/tabela ["VENDA" "HORA" "FORMA" "TOTAL" "STATUS"]
            (map (fn [v] [(str "<a href=\"/caixa/vendas/" (:id v) "\">#" (:id v) "</a>") (c/data-hora (:criado_em v))
                          (h (get venda/nomes-formas (:forma v))) (c/moeda (:total v)) (c/tag (:status v))])
                 vendas)
            "Nenhuma venda neste caixa ainda."))

(defn terminais
  "Escolha do terminal (caixa físico) deste PDV."
  [usuario {:keys [terminais mensagem alerta]}]
  (pagina usuario "Escolher terminal"
          (str (c/aviso mensagem alerta)
               (c/cabecalho "Em qual terminal você está?" "Cada terminal tem o próprio caixa e a própria gaveta.")
               (c/tabela ["LOJA" "TERMINAL" "SITUAÇÃO" ""]
                         (map (fn [t] [(h (:loja t)) (h (:nome t)) (if (:caixa_aberto t) "caixa aberto" "caixa fechado")
                                       (c/form-post "/caixa/terminal"
                                                    (str (c/oculto "terminal_id" (:id t)) (c/botao "Usar este terminal")))])
                              terminais)
                         "Nenhum terminal ativo. Um administrador cadastra terminais em Lojas."))))

(defn fechado
  "Caixa fechado: abertura e últimos fechamentos."
  [usuario {:keys [terminal historico mensagem alerta]}]
  (pagina usuario "Caixa"
          (str (c/aviso mensagem alerta)
               (c/cabecalho "Caixa fechado" (str (:loja terminal) " · " (:nome terminal)
                                                 ". Abra o caixa com o fundo de troco para começar a vender."))
               (c/form-post "/caixa/abrir"
                            (str (c/campo {:nome "fundo" :rotulo "Fundo de troco (R$)" :valor "100,00" :attrs "inputmode=\"decimal\""})
                                 "<p>" (c/botao "Abrir caixa") "</p>")
                            nil "form-card")
               (c/painel "Últimos fechamentos"
                         (c/tabela ["CAIXA" "ABERTO" "FECHADO" "ESPERADO" "CONTADO"]
                                   (map (fn [x] [(str "<a href=\"/caixa/" (:id x) "\">#" (:id x) "</a>")
                                                 (c/data-hora (:aberto_em x)) (c/data-hora (:fechado_em x))
                                                 (c/moeda (:esperado_dinheiro x)) (c/moeda (:contado_dinheiro x))])
                                        historico)
                                   "Nenhum caixa fechado ainda.")))))

(defn- linha-produto
  [campos p]
  (let [k (str "q_" (:id p))]
    [(h (:nome p)) (c/moeda (:preco p)) (str (:estoque p))
     (if (pos? (:estoque p))
       (str "<input name=\"" k "\" aria-label=\"Quantidade de " (h (:nome p)) "\" inputmode=\"numeric\" size=\"4\" value=\""
            (h (get campos (keyword k) "")) "\">")
       "<span class=\"usuario\">sem estoque</span>")]))

(defn pdv
  "PDV com caixa aberto."
  [usuario {:keys [caixa produtos formas conferencia vendas campos erros mensagem alerta]}]
  (pagina usuario "Caixa"
          (str (c/aviso mensagem alerta)
               (c/cabecalho (str "Caixa #" (:id caixa))
                            (str (:loja caixa) " · " (:terminal caixa) " · aberto por " (:aberto_por caixa) "."))
               (c/form-post "/caixa/vendas"
                            (str (c/aviso (:itens erros) true)
                                 (c/tabela ["PRODUTO" "PREÇO" "ESTOQUE" "QTD."] (map #(linha-produto campos %) produtos))
                                 (c/campo {:nome "desconto" :rotulo "Desconto (R$ ou %)" :valor (:desconto campos) :erro (:desconto erros)})
                                 (c/selecao {:nome "forma" :rotulo "Forma de pagamento" :valor (:forma campos) :erro (:forma erros)
                                             :opcoes (map (fn [f] [(:valor f) (:rotulo f)]) formas)})
                                 (c/campo {:nome "recebido" :rotulo "Valor recebido em dinheiro (R$)" :valor (:recebido campos)
                                           :erro (:recebido erros) :attrs "inputmode=\"decimal\""})
                                 (c/campo {:nome "cpf" :rotulo "CPF na nota (opcional)" :valor (:cpf campos)
                                           :erro (:cpf erros) :attrs "inputmode=\"numeric\""})
                                 "<p>" (c/botao "Registrar venda") "</p>")
                            nil "form-card")
               (c/painel "Caixa agora" (conferencia-html conferencia))
               (c/painel "Últimas vendas" (vendas-html vendas))
               (c/painel "Sangria ou suprimento"
                         (c/form-post "/caixa/movimentos"
                                      (str (c/selecao {:nome "tipo" :rotulo "Tipo" :valor "sangria"
                                                       :opcoes [["sangria" "Sangria (retirada)"] ["suprimento" "Suprimento (reforço)"]]})
                                           (c/campo {:nome "valor" :rotulo "Valor (R$)" :attrs "inputmode=\"decimal\""})
                                           (c/campo {:nome "motivo" :rotulo "Motivo"})
                                           "<p>" (c/botao "Lançar" "sec") "</p>")))
               "<p class=\"acoes\">" (c/link "/caixa/fechamento" "Fechar caixa") "</p>")))

(defn- pix-html
  [{:keys [copia_e_cola qr recebedor]}]
  (str "<div class=\"detail-card pix\"><h3>Pague com PIX</h3>" (qrcode/svg qr)
       "<p><strong>Recebedor:</strong> " (h recebedor) "</p>"
       "<p><strong>PIX copia e cola:</strong><br><code class=\"copia-e-cola\">" (h copia_e_cola) "</code></p></div>"))

(defn venda
  "Cupom de uma venda."
  [usuario {:keys [venda pix pode_cancelar mensagem alerta]}]
  (let [v venda]
    (pagina usuario (str "Venda #" (:id v))
            (str (c/aviso mensagem alerta)
                 "<h2>Venda #" (:id v) " " (c/tag (:status v)) "</h2>"
                 "<div class=\"detail-card\"><p><strong>Data:</strong> " (c/data-hora (:criado_em v))
                 "<br><strong>Operador:</strong> " (h (:operador v))
                 "<br><strong>Loja:</strong> " (h (:loja v))
                 "<br><strong>Forma:</strong> " (h (:forma_nome v))
                 (if (str/blank? (:cpf_nota v)) "" (str "<br><strong>CPF na nota:</strong> " (h (:cpf_nota v))))
                 "</p></div>"
                 (c/tabela ["ITEM" "QTD." "UNITÁRIO" "TOTAL"]
                           (concat (map (fn [i] [(str (h (:nome i)) (if (:promocao i) (str "<br><small>" (h (:promocao i)) ": − "
                                                                                           (c/moeda (:desconto i)) "</small>") ""))
                                                 (str (:quantidade i)) (c/moeda (:preco_unitario i)) (c/moeda (:total i))])
                                        (:itens v))
                                   [["Subtotal" "" "" (c/moeda (:subtotal v))]
                                    ["Promoções" "" "" (str "− " (c/moeda (:desconto_promocoes v)))]
                                    ["Desconto" "" "" (str "− " (c/moeda (:desconto v)))]
                                    ["<strong>Total</strong>" "" "" (str "<strong>" (c/moeda (:total v)) "</strong>")]]
                                   (when (:recebido v)
                                     [["Recebido" "" "" (c/moeda (:recebido v))] ["Troco" "" "" (c/moeda (:troco v))]])))
                 (if pix (pix-html pix) "")
                 (if (:motivo_cancelamento v)
                   (str "<p class=\"alerta\">Cancelada por " (h (:cancelada_por v)) ": " (h (:motivo_cancelamento v)) "</p>")
                   "")
                 "<div class=\"acoes\">" (c/link "/caixa" "Voltar ao caixa")
                 (if pix (c/form-post (str "/caixa/vendas/" (:id v) "/pix") (c/botao "Confirmar recebimento do PIX")) "")
                 (if pode_cancelar
                   (c/form-post (str "/caixa/vendas/" (:id v) "/cancelar")
                                (str "<input name=\"motivo\" aria-label=\"Motivo do cancelamento\" placeholder=\"Motivo do cancelamento\">"
                                     (c/botao "Cancelar venda" "perigo"))
                                "Cancelar esta venda e devolver o estoque?" "acoes")
                   "")
                 "</div>"))))

(defn fechamento
  "Conferência e formulário de fechamento."
  [usuario {:keys [caixa conferencia pendentes_pix mensagem alerta]}]
  (pagina usuario "Fechar caixa"
          (str (c/aviso mensagem alerta)
               (c/cabecalho (str "Fechar caixa #" (:id caixa)) "Conte o dinheiro da gaveta e confira com o esperado.")
               (if (pos? pendentes_pix)
                 (c/aviso (str pendentes_pix " venda(s) PIX pendente(s): confirme ou cancele antes de fechar.") true)
                 "")
               (c/painel "Conferência" (conferencia-html conferencia))
               (c/form-post "/caixa/fechar"
                            (str (c/campo {:nome "contado" :rotulo "Dinheiro contado na gaveta (R$)" :attrs "inputmode=\"decimal\" required"})
                                 (c/campo {:nome "observacao" :rotulo "Observação"})
                                 "<p class=\"acoes\">" (c/botao "Fechar caixa") (c/link "/caixa" "Voltar") "</p>")
                            "Fechar o caixa agora?" "form-card"))))

(defn resumo
  "Resumo de um caixa."
  [usuario {:keys [caixa conferencia movimentos vendas mensagem alerta]}]
  (pagina usuario (str "Caixa #" (:id caixa))
          (str (c/aviso mensagem alerta)
               (c/cabecalho (str "Caixa #" (:id caixa))
                            (str "Aberto em " (c/data-hora (:aberto_em caixa)) " por " (:aberto_por caixa)
                                 (if (:fechado_em caixa)
                                   (str "; fechado em " (c/data-hora (:fechado_em caixa)) " por " (:fechado_por caixa) ".")
                                   " (ainda aberto).")))
               (c/painel "Conferência" (conferencia-html conferencia))
               (c/painel "Sangrias e suprimentos"
                         (c/tabela ["TIPO" "VALOR" "MOTIVO" "POR"]
                                   (map (fn [m] [(h (:tipo m)) (c/moeda (:valor m)) (h (:motivo m)) (h (:usuario m))]) movimentos)
                                   "Nenhum lançamento."))
               (c/painel "Vendas" (vendas-html vendas))
               "<p>" (c/link "/caixa" "Voltar ao caixa") "</p>")))
