;; bakery.view.components — peças HTML das páginas sem JavaScript.
;;
;; O React é a interface principal; estas funções montam a versão HTML que o
;; servidor entrega antes do JS carregar (ou sem JS). Todo texto dinâmico passa
;; por `h`; células de `table` já chegam escapadas.
(ns bakery.view.components
  (:require [clojure.string :as str]
            [bakery.util.format :as format]
            [bakery.view.layout :refer [h]]))

(defn currency [v] (h (format/currency (or v "0"))))

(defn date-time [iso] (if (str/blank? (str iso)) "" (h (format/date-time iso))))

(def ^:private status-labels
  "Rótulo pt-BR de cada status gravado em inglês. CANCELLED fica no feminino
  (venda, encomenda); o pedido usa `order-status-label`."
  {"RECEIVED" "RECEBIDO" "CONFIRMED" "CONFIRMADO" "DISPATCHED" "DESPACHADO"
   "DELIVERED" "ENTREGUE" "CANCELLED" "CANCELADA" "SCHEDULED" "AGENDADA"
   "IN_PRODUCTION" "EM PRODUÇÃO" "READY" "PRONTA" "PAID" "PAGA" "PENDING" "PENDENTE"})

(defn status-label [status] (get status-labels status status))

(defn order-status-label
  [status]
  (if (= status "CANCELLED") "CANCELADO" (status-label status)))

(defn tag
  ([status] (tag status (status-label status)))
  ([status label] (str "<span class=\"tag " (h status) "\">" (h label) "</span>")))

(defn link [href label & [class]]
  (str "<a class=\"btn " (or class "sec") "\" href=\"" (h href) "\">" (h label) "</a>"))

(defn hidden [name value]
  (str "<input type=\"hidden\" name=\"" (h name) "\" value=\"" (h value) "\">"))

(defn form-post
  "Formulário POST para `action`; `confirmation` pede confirmação no navegador."
  [action content & [confirmation class]]
  (str "<form method=\"post\" action=\"" (h action) "\""
       (if class (str " class=\"" class "\"") "")
       (if confirmation (str " onsubmit=\"return confirm('" (h confirmation) "')\"") "")
       ">" content "</form>"))

(defn button [label & [class]]
  (str "<button class=\"btn " (or class "") "\" type=\"submit\">" (h label) "</button>"))

(defn- error-msg [msg] (if msg (str "<div class=\"error\">" (h msg) "</div>") ""))

(defn field
  "Rótulo + input. `opts`: {:name :label :value :error :kind :attrs}."
  [{:keys [name label value error kind attrs]}]
  (str "<label for=\"" (h name) "\">" (h label) "</label>"
       "<input id=\"" (h name) "\" name=\"" (h name) "\" type=\"" (or kind "text") "\" value=\"" (h value) "\" "
       (or attrs "") ">" (error-msg error)))

(defn selection
  "Rótulo + select. `options`: [[valor rótulo]]."
  [{:keys [name label value error options]}]
  (str "<label for=\"" (h name) "\">" (h label) "</label><select id=\"" (h name) "\" name=\"" (h name) "\">"
       (str/join "" (map (fn [[v r]] (str "<option value=\"" (h v) "\"" (if (= v value) " selected" "") ">" (h r) "</option>"))
                         options))
       "</select>" (error-msg error)))

(defn table
  "Tabela com `headers` (strings) e `lines` (vetores de células HTML)."
  [headers lines & [blank]]
  (if (empty? lines)
    (str "<p class=\"empty-state\">" (h (or blank "Nada por aqui.")) "</p>")
    (str "<div class=\"table-scroll\"><table><thead><tr>"
         (str/join "" (map #(str "<th>" (h %) "</th>") headers))
         "</tr></thead><tbody>"
         (str/join "" (map (fn [cels] (str "<tr>" (str/join "" (map #(str "<td>" % "</td>") cels)) "</tr>")) lines))
         "</tbody></table></div>")))

(defn stats
  "Cartões de indicadores: [[rótulo valor dica]]."
  [items]
  (str "<section class=\"stats\">"
       (str/join "" (map (fn [[r v d]] (str "<div class=\"stat\"><span class=\"stat-label\">" (h r) "</span>"
                                            "<strong>" (h v) "</strong><small>" (h d) "</small></div>"))
                         items))
       "</section>"))

(defn panel
  "Seção com título e conteúdo."
  [title content]
  (str "<section class=\"panel\"><div class=\"panel-heading\"><h3>" (h title) "</h3></div>"
       "<div class=\"panel-body\">" content "</div></section>"))

(defn header [title description]
  (str "<h2>" (h title) "</h2>" (if description (str "<p class=\"page-description\">" (h description) "</p>") "")))

(defn notice [text & [alert?]]
  (if (str/blank? (str text)) "" (str "<p class=\"" (if alert? "alert" "flash") "\">" (h text) "</p>")))
