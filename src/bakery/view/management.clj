;; bakery.view.management — páginas HTML (sem JavaScript) do painel, relatórios,
;; auditoria e conta.
(ns bakery.view.management
  (:require [clojure.string :as str]
            [bakery.view.components :as c]
            [bakery.view.layout :refer [h page]]))

(defn- preorders-html
  [xs blank]
  (c/table ["HORA" "CLIENTE" "ENCOMENDA" "STATUS"]
            (map (fn [e] [(h (subs (str (:local_pickup e) "T00:00") 11 16))
                          (str "<a href=\"/preorders/" (:id e) "\">" (h (:customer e)) "</a>")
                          (h (:description e)) (c/tag (:status e))])
                 xs)
            blank))

(defn dashboard
  "Painel do dia."
  [user {:keys [today_text counter ifood indicators register orders_in_progress preorders_today
                   preorders_tomorrow low_stock top outbox]}]
  (page user "Painel"
          (str (c/header (str "Hoje é " today_text) "O resumo da padaria em tempo real.")
               (c/stats [["Vendido hoje" (c/currency (:revenue indicators)) "Balcão + iFood"]
                         ["Vendas no balcão" (str (:sales counter)) (str "Ticket médio " (c/currency (:average_ticket indicators)))]
                         ["Pedidos iFood" (str (:orders ifood)) (str orders_in_progress " em andamento")]])
               (c/panel "Caixa"
                         (if register
                           (str "<p>Caixa #" (:id register) " aberto por " (h (:opened_by register)) ". "
                                (c/link "/register" "Ir para o PDV" "") "</p>")
                           (str "<p>Nenhum caixa aberto. " (c/link "/register" "Abrir caixa" "") "</p>")))
               (c/panel "Encomendas para hoje" (preorders-html preorders_today "Nenhuma encomenda para hoje."))
               (c/panel "Encomendas para amanhã" (preorders-html preorders_tomorrow "Nenhuma encomenda para amanhã."))
               (c/panel "Estoque abaixo do mínimo"
                         (c/table ["PRODUTO" "LOJA" "ESTOQUE" "MÍNIMO"]
                                   (map (fn [p] [(str "<a href=\"/products/" (:id p) "\">" (h (:name p)) "</a>")
                                                 (h (:store p)) (str (:stock p)) (str (:minimum_stock p))])
                                        low_stock)
                                   "Tudo abastecido."))
               (c/panel "Mais vendidos (30 dias)"
                         (c/table ["PRODUTO" "UNIDADES" "FATURAMENTO"]
                                   (map (fn [p] [(h (:name p)) (str (:quantity p)) (c/currency (:revenue p))]) top)
                                   "Sem vendas no período."))
               (if outbox
                 (c/panel "Integrações (outbox)"
                           (str "<p>" (:pending outbox) " mensagens pendentes, " (:with_error outbox) " com erro, "
                                (:sent_today outbox) " enviadas hoje.</p>"))
                 ""))))

(defn reports
  "Relatório do período."
  [user {:keys [from to counter ifood preorders losses indicators by_method series top message]}]
  (page user "Relatórios"
          (str (c/notice message)
               (c/header "Relatórios" (str "De " from " até " to "."))
               "<form method=\"get\" action=\"/reports\" class=\"actions\">"
               "<input type=\"date\" name=\"from\" aria-label=\"De\" value=\"" (h from) "\">"
               "<input type=\"date\" name=\"to\" aria-label=\"Até\" value=\"" (h to) "\">"
               (c/button "Filtrar" "sec")
               "<a class=\"btn sec\" href=\"/reports/sales.csv?de=" (h from) "&amp;to=" (h to) "\" download>Exportar CSV</a></form>"
               (c/form-post "/reports/summary" (c/button "Enviar resumo de hoje por e-mail" "sec") nil "actions")
               (c/stats [["Faturamento" (c/currency (:revenue indicators)) "Balcão + iFood"]
                         ["Ticket médio no balcão" (c/currency (:average_ticket indicators)) (str (:sales counter) " vendas")]
                         ["iFood" (c/currency (:revenue ifood)) (str (:orders ifood) " pedidos")]])
               (c/stats [["Descontos" (c/currency (:discounts counter)) "No balcão"]
                         ["Cancelamentos" (str (:cancelled counter)) (c/currency (:cancelled_value counter))]
                         ["Perdas" (str (:units losses) " un.") (c/currency (:value losses))]])
               (c/panel "Por dia"
                         (c/table ["DIA" "BALCÃO" "IFOOD" "TOTAL"]
                                   (map (fn [d] [(h (:label d)) (c/currency (:counter d)) (c/currency (:ifood d)) (c/currency (:total d))]) series)))
               (c/panel "Por forma de pagamento"
                         (c/table ["FORMA" "VENDAS" "TOTAL" "%"]
                                   (map (fn [f] [(h (:label f)) (str (:n f)) (c/currency (:total f)) (str (:percent f) "%")]) by_method)
                                   "Sem vendas no período."))
               (c/panel "Mais vendidos"
                         (c/table ["PRODUTO" "UNIDADES" "FATURAMENTO"]
                                   (map (fn [p] [(h (:name p)) (str (:quantity p)) (c/currency (:revenue p))]) top)
                                   "Sem vendas no período."))
               (c/panel "Encomendas"
                         (str "<p>" (:preorders preorders) " registradas; sinais de " (c/currency (:deposits preorders))
                              "; entregues somam " (c/currency (:delivered preorders)) ".</p>")))))

(defn audit
  "Trilha de auditoria."
  [user {:keys [records actions action]}]
  (page user "Auditoria"
          (str (c/header "Auditoria" "Quem fez o quê, e quando.")
               "<form method=\"get\" action=\"/audit\" class=\"actions\">"
               (c/selection {:name "action" :label "Área" :value action :options (cons ["" "Todas"] (map (fn [a] [a a]) actions))})
               "<input name=\"user\" aria-label=\"Usuário\" placeholder=\"Usuário\">" (c/button "Filtrar" "sec") "</form>"
               (c/table ["QUANDO" "USUÁRIO" "AÇÃO" "REGISTRO" "DETALHE"]
                         (map (fn [r] [(c/date-time (:created_at r)) (h (:user_name r)) (h (:action r))
                                       (h (if (:entity r) (str (:entity r) " #" (:entity_id r)) ""))
                                       (h (:detail r))])
                              records)
                         "Nenhum registro."))))

(defn account
  "Minha conta e troca de senha."
  [user {:keys [account errors message]}]
  (page user "Minha conta"
          (str (c/notice message)
               (c/header "Minha conta" (str (:name account) " · " (:email account) " · " (:role account)))
               (c/form-post "/account/password"
                            (str "<h3>Trocar senha</h3>"
                                 (c/field {:name "current" :label "Senha atual" :kind "password" :error (:current errors) :attrs "required autocomplete=\"current-password\""})
                                 (c/field {:name "new" :label "Nova senha" :kind "password" :error (:new errors) :attrs "required autocomplete=\"new-password\""})
                                 (c/field {:name "confirmation" :label "Confirme a nova senha" :kind "password" :error (:confirmation errors) :attrs "required autocomplete=\"new-password\""})
                                 "<p>" (c/button "Trocar senha") "</p>")
                            nil "form-card"))))
