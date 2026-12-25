;; bakery.view.orders — painel dos pedidos recebidos do iFood.
(ns bakery.view.orders
  (:require [clojure.string :as str]
            [bakery.util.format :as format]
            [bakery.model.order :as order]
            [bakery.view.components :as c]
            [bakery.view.layout :refer [h page flash]]))

(def messages
  {"simulated" "Pedido simulado publicado no Kafka; o worker vai gravá-lo em instantes."
   "status" "Status atualizado; o evento segue pela outbox para o Kafka."
   "conflict" "O pedido mudou de status enquanto você agia; confira e tente de novo."
   "no-kafka" "Kafka indisponível: o pedido simulado não foi publicado."})

(defn- tag [status] (c/tag status (c/order-status-label status)))

(defn- filters
  [active count]
  (let [n (into {} (map (fn [c] [(:status c) (:n c)]) count))]
    (str "<p class=\"actions\"><a class=\"btn" (if (str/blank? active) "" " sec") "\" href=\"/orders\">Todos</a>"
         (str/join "" (map (fn [s]
                             (str "<a class=\"btn" (if (= s active) "" " sec") "\" href=\"/orders?status=" s "\">"
                                  (c/order-status-label s) " (" (get n s 0) ")</a>"))
                           order/valid-statuses))
         "</p>")))

(defn- line
  [p]
  (str "<tr><td><a href=\"/orders/" (:id p) "\">#" (h (:code p)) "</a></td>"
       "<td>" (h (:customer p)) "</td>"
       "<td class=\"num\">" (h (format/currency (:total p))) "</td>"
       "<td>" (tag (:status p)) "</td>"
       "<td>" (h (format/date-time (:received_at p)))
       " <span class=\"user\">(há " (format/minutes-since (:received_at p)) " min)</span></td></tr>"))

(defn listing
  [{:keys [user orders status count msg]}]
  (page
   user "Pedidos iFood"
   (str (flash messages msg)
        "<h2>Pedidos iFood</h2><p class=\"page-description\">Acompanhe cada pedido, da chegada até a entrega.</p>"
        "<section class=\"panel\"><div class=\"panel-heading\"><div><h3>Central de pedidos</h3><p>Filtre por status e abra um pedido para continuar.</p></div>"
        "<form method=\"post\" action=\"/orders/simulate\" class=\"actions\">"
        "<button class=\"btn\" type=\"submit\">+ Simular pedido</button>"
        "<a class=\"btn sec\" href=\"/orders\">Atualizar</a></form></div>"
        "<div class=\"toolbar\">" (filters status count) "</div>"
        (if (empty? orders)
          "<p class=\"empty-state\">Nenhum pedido por aqui. Novos pedidos aparecerão após o recebimento.</p>"
          (str "<div class=\"table-scroll\"><table><thead><tr><th>PEDIDO</th><th>CLIENTE</th><th class=\"num\">TOTAL</th>"
               "<th>STATUS</th><th>RECEBIDO</th></tr></thead><tbody>"
               (str/join "" (map line orders)) "</tbody></table></div>")) "</section>")))

(defn- item
  [i]
  (str "<tr><td>" (h (:name i)) (if (:product_id i) "" " <span class=\"user\">(sem produto)</span>") "</td>"
       "<td class=\"num\">" (:quantity i) "</td>"
       "<td class=\"num\">" (h (format/currency (:unit_price i))) "</td>"
       "<td class=\"num\">" (h (format/currency (:total i))) "</td></tr>"))

(defn- action-button
  [p action]
  (str "<form method=\"post\" action=\"/orders/" (:id p) "/status\">"
       "<input type=\"hidden\" name=\"action\" value=\"" action "\">"
       "<input type=\"hidden\" name=\"from\" value=\"" (h (:status p)) "\">"
       "<button class=\"btn" (if (= action "cancel") " danger" "") "\" type=\"submit\">"
       (str/capitalize action) "</button></form>"))

(defn detail
  [{:keys [user order msg]}]
  (let [p order]
    (page
     user (str "Pedido #" (:code p))
     (str (flash messages msg)
          "<h2>Pedido #" (h (:code p)) " " (tag (:status p)) "</h2>"
          "<div class=\"detail-card\"><p><strong>Cliente:</strong> " (h (:customer p)) "<br><strong>Entrega:</strong> " (h (:address p))
          "<br><strong>Recebido:</strong> " (h (format/date-time (:received_at p)))
          "<br><strong>iFood:</strong> <code>" (h (:ifood_id p)) "</code>"
          "</p></div>"
          "<div class=\"panel table-scroll\"><table><thead><tr><th>Item</th><th class=\"num\">Qtd.</th><th class=\"num\">Unitário</th>"
          "<th class=\"num\">Total</th></tr></thead><tbody>"
          (str/join "" (map item (:items p)))
          "<tr><td colspan=\"3\">Subtotal</td><td class=\"num\">" (h (format/currency (:subtotal p))) "</td></tr>"
          "<tr><td colspan=\"3\">Entrega</td><td class=\"num\">" (h (format/currency (:delivery_fee p))) "</td></tr>"
          "<tr><th colspan=\"3\">Total</th><th class=\"num\">" (h (format/currency (:total p))) "</th></tr>"
          "</tbody></table></div>"
          "<div class=\"actions\"><a class=\"btn sec\" href=\"/orders\">Voltar</a>"
          (str/join "" (map #(action-button p %) (order/possible-actions (:status p))))
          "</div>"))))
