;; padaria.view.gestao — páginas HTML (sem JavaScript) do painel, relatórios,
;; auditoria e conta.
(ns padaria.view.gestao
  (:require [clojure.string :as str]
            [padaria.view.componentes :as c]
            [padaria.view.layout :refer [h pagina]]))

(defn- encomendas-html
  [xs vazio]
  (c/tabela ["HORA" "CLIENTE" "ENCOMENDA" "STATUS"]
            (map (fn [e] [(h (subs (str (:retirada_local e) "T00:00") 11 16))
                          (str "<a href=\"/encomendas/" (:id e) "\">" (h (:cliente e)) "</a>")
                          (h (:descricao e)) (c/tag (:status e))])
                 xs)
            vazio))

(defn painel
  "Painel do dia."
  [usuario {:keys [hoje_texto balcao ifood indicadores caixa pedidos_em_andamento encomendas_hoje
                   encomendas_amanha estoque_baixo top outbox]}]
  (pagina usuario "Painel"
          (str (c/cabecalho (str "Hoje é " hoje_texto) "O resumo da padaria em tempo real.")
               (c/stats [["Vendido hoje" (c/moeda (:faturamento indicadores)) "Balcão + iFood"]
                         ["Vendas no balcão" (str (:vendas balcao)) (str "Ticket médio " (c/moeda (:ticket_medio indicadores)))]
                         ["Pedidos iFood" (str (:pedidos ifood)) (str pedidos_em_andamento " em andamento")]])
               (c/painel "Caixa"
                         (if caixa
                           (str "<p>Caixa #" (:id caixa) " aberto por " (h (:aberto_por caixa)) ". "
                                (c/link "/caixa" "Ir para o PDV" "") "</p>")
                           (str "<p>Nenhum caixa aberto. " (c/link "/caixa" "Abrir caixa" "") "</p>")))
               (c/painel "Encomendas para hoje" (encomendas-html encomendas_hoje "Nenhuma encomenda para hoje."))
               (c/painel "Encomendas para amanhã" (encomendas-html encomendas_amanha "Nenhuma encomenda para amanhã."))
               (c/painel "Estoque abaixo do mínimo"
                         (c/tabela ["PRODUTO" "LOJA" "ESTOQUE" "MÍNIMO"]
                                   (map (fn [p] [(str "<a href=\"/produtos/" (:id p) "\">" (h (:nome p)) "</a>")
                                                 (h (:loja p)) (str (:estoque p)) (str (:estoque_minimo p))])
                                        estoque_baixo)
                                   "Tudo abastecido."))
               (c/painel "Mais vendidos (30 dias)"
                         (c/tabela ["PRODUTO" "UNIDADES" "FATURAMENTO"]
                                   (map (fn [p] [(h (:nome p)) (str (:quantidade p)) (c/moeda (:faturamento p))]) top)
                                   "Sem vendas no período."))
               (if outbox
                 (c/painel "Integrações (outbox)"
                           (str "<p>" (:pendentes outbox) " mensagens pendentes, " (:com_erro outbox) " com erro, "
                                (:enviadas_hoje outbox) " enviadas hoje.</p>"))
                 ""))))

(defn relatorios
  "Relatório do período."
  [usuario {:keys [de ate balcao ifood encomendas perdas indicadores por_forma serie top mensagem]}]
  (pagina usuario "Relatórios"
          (str (c/aviso mensagem)
               (c/cabecalho "Relatórios" (str "De " de " até " ate "."))
               "<form method=\"get\" action=\"/relatorios\" class=\"acoes\">"
               "<input type=\"date\" name=\"de\" aria-label=\"De\" value=\"" (h de) "\">"
               "<input type=\"date\" name=\"ate\" aria-label=\"Até\" value=\"" (h ate) "\">"
               (c/botao "Filtrar" "sec")
               "<a class=\"btn sec\" href=\"/relatorios/vendas.csv?de=" (h de) "&amp;ate=" (h ate) "\" download>Exportar CSV</a></form>"
               (c/form-post "/relatorios/resumo" (c/botao "Enviar resumo de hoje por e-mail" "sec") nil "acoes")
               (c/stats [["Faturamento" (c/moeda (:faturamento indicadores)) "Balcão + iFood"]
                         ["Ticket médio no balcão" (c/moeda (:ticket_medio indicadores)) (str (:vendas balcao) " vendas")]
                         ["iFood" (c/moeda (:faturamento ifood)) (str (:pedidos ifood) " pedidos")]])
               (c/stats [["Descontos" (c/moeda (:descontos balcao)) "No balcão"]
                         ["Cancelamentos" (str (:canceladas balcao)) (c/moeda (:valor_cancelado balcao))]
                         ["Perdas" (str (:unidades perdas) " un.") (c/moeda (:valor perdas))]])
               (c/painel "Por dia"
                         (c/tabela ["DIA" "BALCÃO" "IFOOD" "TOTAL"]
                                   (map (fn [d] [(h (:rotulo d)) (c/moeda (:balcao d)) (c/moeda (:ifood d)) (c/moeda (:total d))]) serie)))
               (c/painel "Por forma de pagamento"
                         (c/tabela ["FORMA" "VENDAS" "TOTAL" "%"]
                                   (map (fn [f] [(h (:rotulo f)) (str (:n f)) (c/moeda (:total f)) (str (:percentual f) "%")]) por_forma)
                                   "Sem vendas no período."))
               (c/painel "Mais vendidos"
                         (c/tabela ["PRODUTO" "UNIDADES" "FATURAMENTO"]
                                   (map (fn [p] [(h (:nome p)) (str (:quantidade p)) (c/moeda (:faturamento p))]) top)
                                   "Sem vendas no período."))
               (c/painel "Encomendas"
                         (str "<p>" (:encomendas encomendas) " registradas; sinais de " (c/moeda (:sinais encomendas))
                              "; entregues somam " (c/moeda (:entregues encomendas)) ".</p>")))))

(defn auditoria
  "Trilha de auditoria."
  [usuario {:keys [registros acoes acao]}]
  (pagina usuario "Auditoria"
          (str (c/cabecalho "Auditoria" "Quem fez o quê, e quando.")
               "<form method=\"get\" action=\"/auditoria\" class=\"acoes\">"
               (c/selecao {:nome "acao" :rotulo "Área" :valor acao :opcoes (cons ["" "Todas"] (map (fn [a] [a a]) acoes))})
               "<input name=\"usuario\" aria-label=\"Usuário\" placeholder=\"Usuário\">" (c/botao "Filtrar" "sec") "</form>"
               (c/tabela ["QUANDO" "USUÁRIO" "AÇÃO" "REGISTRO" "DETALHE"]
                         (map (fn [r] [(c/data-hora (:criado_em r)) (h (:usuario_nome r)) (h (:acao r))
                                       (h (if (:entidade r) (str (:entidade r) " #" (:entidade_id r)) ""))
                                       (h (:detalhe r))])
                              registros)
                         "Nenhum registro."))))

(defn conta
  "Minha conta e troca de senha."
  [usuario {:keys [conta erros mensagem]}]
  (pagina usuario "Minha conta"
          (str (c/aviso mensagem)
               (c/cabecalho "Minha conta" (str (:nome conta) " · " (:email conta) " · " (:papel conta)))
               (c/form-post "/conta/senha"
                            (str "<h3>Trocar senha</h3>"
                                 (c/campo {:nome "atual" :rotulo "Senha atual" :tipo "password" :erro (:atual erros) :attrs "required autocomplete=\"current-password\""})
                                 (c/campo {:nome "nova" :rotulo "Nova senha" :tipo "password" :erro (:nova erros) :attrs "required autocomplete=\"new-password\""})
                                 (c/campo {:nome "confirmacao" :rotulo "Confirme a nova senha" :tipo "password" :erro (:confirmacao erros) :attrs "required autocomplete=\"new-password\""})
                                 "<p>" (c/botao "Trocar senha") "</p>")
                            nil "form-card"))))
