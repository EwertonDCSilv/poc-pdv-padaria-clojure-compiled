;; bakery.view.register — páginas HTML (sem JavaScript) do PDV e do caixa.
(ns bakery.view.register
  (:require [clojure.string :as str]
            [bakery.model.sale :as sale]
            [bakery.util.qrcode :as qrcode]
            [bakery.view.components :as c]
            [bakery.view.layout :refer [h page]]))

(defn- reconciliation-html
  [conf]
  (c/table ["ITEM" "VALOR"]
            (concat [["Fundo de troco" (c/currency (:cash_float conf))]]
                    (map (fn [f] [(str (h (:label f)) " (" (:n f) ")") (c/currency (:total f))]) (:payment_methods conf))
                    [["Suprimentos" (c/currency (:deposits conf))]
                     ["Sangrias" (str "− " (c/currency (:withdrawals conf)))]
                     ["<strong>Dinheiro esperado na gaveta</strong>" (str "<strong>" (c/currency (:expected_cash conf)) "</strong>")]]
                    (when (:counted_cash conf)
                      [["Dinheiro contado" (c/currency (:counted_cash conf))]
                       ["Diferença" (c/currency (:difference conf))]]))))

(defn- sales-html
  [sales]
  (c/table ["VENDA" "HORA" "FORMA" "TOTAL" "STATUS"]
            (map (fn [v] [(str "<a href=\"/register/sales/" (:id v) "\">#" (:id v) "</a>") (c/date-time (:created_at v))
                          (h (get sale/method-names (:method v))) (c/currency (:total v)) (c/tag (:status v))])
                 sales)
            "Nenhuma venda neste caixa ainda."))

(defn terminals
  "Escolha do terminal (caixa físico) deste PDV."
  [user {:keys [terminals message alert]}]
  (page user "Escolher terminal"
          (str (c/notice message alert)
               (c/header "Em qual terminal você está?" "Cada terminal tem o próprio caixa e a própria gaveta.")
               (c/table ["LOJA" "TERMINAL" "SITUAÇÃO" ""]
                         (map (fn [t] [(h (:store t)) (h (:name t)) (if (:register_open t) "caixa aberto" "caixa fechado")
                                       (c/form-post "/register/terminal"
                                                    (str (c/hidden "terminal_id" (:id t)) (c/button "Usar este terminal")))])
                              terminals)
                         "Nenhum terminal ativo. Um administrador cadastra terminais em Lojas."))))

(defn closed
  "Caixa fechado: abertura e últimos fechamentos."
  [user {:keys [terminal history message alert]}]
  (page user "Caixa"
          (str (c/notice message alert)
               (c/header "Caixa fechado" (str (:store terminal) " · " (:name terminal)
                                                 ". Abra o caixa com o fundo de troco para começar a vender."))
               (c/form-post "/register/open"
                            (str (c/field {:name "cash_float" :label "Fundo de troco (R$)" :value "100,00" :attrs "inputmode=\"decimal\""})
                                 "<p>" (c/button "Abrir caixa") "</p>")
                            nil "form-card")
               (c/panel "Últimos fechamentos"
                         (c/table ["CAIXA" "ABERTO" "FECHADO" "ESPERADO" "CONTADO"]
                                   (map (fn [x] [(str "<a href=\"/register/" (:id x) "\">#" (:id x) "</a>")
                                                 (c/date-time (:opened_at x)) (c/date-time (:closed_at x))
                                                 (c/currency (:expected_cash x)) (c/currency (:counted_cash x))])
                                        history)
                                   "Nenhum caixa fechado ainda.")))))

(defn- product-line
  [fields p]
  (let [k (str "q_" (:id p))]
    [(h (:name p)) (c/currency (:price p)) (str (:stock p))
     (if (pos? (:stock p))
       (str "<input name=\"" k "\" aria-label=\"Quantidade de " (h (:name p)) "\" inputmode=\"numeric\" size=\"4\" value=\""
            (h (get fields (keyword k) "")) "\">")
       "<span class=\"user\">sem estoque</span>")]))

(defn pdv
  "PDV com caixa aberto."
  [user {:keys [register products payment_methods reconciliation sales fields errors message alert]}]
  (page user "Caixa"
          (str (c/notice message alert)
               (c/header (str "Caixa #" (:id register))
                            (str (:store register) " · " (:terminal register) " · aberto por " (:opened_by register) "."))
               (c/form-post "/register/sales"
                            (str (c/notice (:items errors) true)
                                 (c/table ["PRODUTO" "PREÇO" "ESTOQUE" "QTY."] (map #(product-line fields %) products))
                                 (c/field {:name "discount" :label "Desconto (R$ ou %)" :value (:discount fields) :error (:discount errors)})
                                 (c/selection {:name "method" :label "Forma de pagamento" :value (:method fields) :error (:method errors)
                                             :options (map (fn [f] [(:value f) (:label f)]) payment_methods)})
                                 (c/field {:name "received" :label "Valor recebido em dinheiro (R$)" :value (:received fields)
                                           :error (:received errors) :attrs "inputmode=\"decimal\""})
                                 (c/field {:name "cpf" :label "CPF na nota (opcional)" :value (:cpf fields)
                                           :error (:cpf errors) :attrs "inputmode=\"numeric\""})
                                 "<p>" (c/button "Registrar venda") "</p>")
                            nil "form-card")
               (c/panel "Caixa agora" (reconciliation-html reconciliation))
               (c/panel "Últimas vendas" (sales-html sales))
               (c/panel "Sangria ou suprimento"
                         (c/form-post "/register/movements"
                                      (str (c/selection {:name "kind" :label "Tipo" :value "withdrawal"
                                                       :options [["withdrawal" "Sangria (retirada)"] ["deposit" "Suprimento (reforço)"]]})
                                           (c/field {:name "value" :label "Valor (R$)" :attrs "inputmode=\"decimal\""})
                                           (c/field {:name "reason" :label "Motivo"})
                                           "<p>" (c/button "Lançar" "sec") "</p>")))
               "<p class=\"actions\">" (c/link "/register/closing" "Fechar caixa") "</p>")))

(defn- pix-html
  [{:keys [copy_paste qr receiver]}]
  (str "<div class=\"detail-card pix\"><h3>Pague com PIX</h3>" (qrcode/svg qr)
       "<p><strong>Recebedor:</strong> " (h receiver) "</p>"
       "<p><strong>PIX copia e cola:</strong><br><code class=\"copy-paste\">" (h copy_paste) "</code></p></div>"))

(defn sale
  "Cupom de uma venda."
  [user {:keys [sale pix can_cancel message alert]}]
  (let [v sale]
    (page user (str "Venda #" (:id v))
            (str (c/notice message alert)
                 "<h2>Venda #" (:id v) " " (c/tag (:status v)) "</h2>"
                 "<div class=\"detail-card\"><p><strong>Data:</strong> " (c/date-time (:created_at v))
                 "<br><strong>Operador:</strong> " (h (:operator v))
                 "<br><strong>Loja:</strong> " (h (:store v))
                 "<br><strong>Forma:</strong> " (h (:method_name v))
                 (if (str/blank? (:receipt_cpf v)) "" (str "<br><strong>CPF na nota:</strong> " (h (:receipt_cpf v))))
                 "</p></div>"
                 (c/table ["ITEM" "QTY." "UNITÁRIO" "TOTAL"]
                           (concat (map (fn [i] [(str (h (:name i)) (if (:promotion i) (str "<br><small>" (h (:promotion i)) ": − "
                                                                                           (c/currency (:discount i)) "</small>") ""))
                                                 (str (:quantity i)) (c/currency (:unit_price i)) (c/currency (:total i))])
                                        (:items v))
                                   [["Subtotal" "" "" (c/currency (:subtotal v))]
                                    ["Promoções" "" "" (str "− " (c/currency (:promotion_discount v)))]
                                    ["Desconto" "" "" (str "− " (c/currency (:discount v)))]
                                    ["<strong>Total</strong>" "" "" (str "<strong>" (c/currency (:total v)) "</strong>")]]
                                   (when (:received v)
                                     [["Recebido" "" "" (c/currency (:received v))] ["Troco" "" "" (c/currency (:change_due v))]])))
                 (if pix (pix-html pix) "")
                 (if (:cancellation_reason v)
                   (str "<p class=\"alert\">Cancelada por " (h (:cancelled_by v)) ": " (h (:cancellation_reason v)) "</p>")
                   "")
                 "<div class=\"actions\">" (c/link "/register" "Voltar ao caixa")
                 (if pix (c/form-post (str "/register/sales/" (:id v) "/pix") (c/button "Confirmar recebimento do PIX")) "")
                 (if can_cancel
                   (c/form-post (str "/register/sales/" (:id v) "/cancel")
                                (str "<input name=\"reason\" aria-label=\"Motivo do cancelamento\" placeholder=\"Motivo do cancelamento\">"
                                     (c/button "Cancelar venda" "danger"))
                                "Cancelar esta venda e devolver o estoque?" "actions")
                   "")
                 "</div>"))))

(defn closing
  "Conferência e formulário de fechamento."
  [user {:keys [register reconciliation pending_pix message alert]}]
  (page user "Fechar caixa"
          (str (c/notice message alert)
               (c/header (str "Fechar caixa #" (:id register)) "Conte o dinheiro da gaveta e confira com o esperado.")
               (if (pos? pending_pix)
                 (c/notice (str pending_pix " venda(s) PIX pendente(s): confirme ou cancele antes de fechar.") true)
                 "")
               (c/panel "Conferência" (reconciliation-html reconciliation))
               (c/form-post "/register/close"
                            (str (c/field {:name "counted" :label "Dinheiro contado na gaveta (R$)" :attrs "inputmode=\"decimal\" required"})
                                 (c/field {:name "note" :label "Observação"})
                                 "<p class=\"actions\">" (c/button "Fechar caixa") (c/link "/register" "Voltar") "</p>")
                            "Fechar o caixa agora?" "form-card"))))

(defn summary
  "Resumo de um caixa."
  [user {:keys [register reconciliation movements sales message alert]}]
  (page user (str "Caixa #" (:id register))
          (str (c/notice message alert)
               (c/header (str "Caixa #" (:id register))
                            (str "Aberto em " (c/date-time (:opened_at register)) " por " (:opened_by register)
                                 (if (:closed_at register)
                                   (str "; fechado em " (c/date-time (:closed_at register)) " por " (:closed_by register) ".")
                                   " (ainda aberto).")))
               (c/panel "Conferência" (reconciliation-html reconciliation))
               (c/panel "Sangrias e suprimentos"
                         (c/table ["TIPO" "VALOR" "MOTIVO" "POR"]
                                   (map (fn [m] [(h (get sale/register-movement-labels (:kind m) (:kind m))) (c/currency (:value m)) (h (:reason m)) (h (:user m))]) movements)
                                   "Nenhum lançamento."))
               (c/panel "Vendas" (sales-html sales))
               "<p>" (c/link "/register" "Voltar ao caixa") "</p>")))
