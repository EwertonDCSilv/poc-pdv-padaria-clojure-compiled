;; padaria.view.pedidos — painel dos pedidos recebidos do iFood.
(ns padaria.view.pedidos
  (:require [clojure.string :as str]
            [padaria.formato :as formato]
            [padaria.model.pedido :as pedido]
            [padaria.view.layout :refer [h pagina flash]]))

(def mensagens
  {"simulado" "Pedido simulado publicado no Kafka; o worker vai gravá-lo em instantes."
   "status" "Status atualizado e evento publicado no Kafka."
   "status-sem-kafka" "Status atualizado, mas o evento não foi publicado (Kafka indisponível)."
   "conflito" "O pedido mudou de status enquanto você agia; confira e tente de novo."
   "sem-kafka" "Kafka indisponível: o pedido simulado não foi publicado."})

(defn- tag [status] (str "<span class=\"tag " (h status) "\">" (h status) "</span>"))

(defn- filtros
  [ativo contagem]
  (let [n (into {} (map (fn [c] [(:status c) (:n c)]) contagem))]
    (str "<p class=\"acoes\"><a class=\"btn" (if (str/blank? ativo) "" " sec") "\" href=\"/pedidos\">Todos</a>"
         (str/join "" (map (fn [s]
                             (str "<a class=\"btn" (if (= s ativo) "" " sec") "\" href=\"/pedidos?status=" s "\">"
                                  s " (" (get n s 0) ")</a>"))
                           pedido/status-validos))
         "</p>")))

(defn- linha
  [p]
  (str "<tr><td><a href=\"/pedidos/" (:id p) "\">#" (h (:codigo p)) "</a></td>"
       "<td>" (h (:cliente p)) "</td>"
       "<td class=\"num\">" (h (formato/moeda (:total p))) "</td>"
       "<td>" (tag (:status p)) "</td>"
       "<td>" (h (formato/data-hora (:recebido_em p)))
       " <span class=\"usuario\">(há " (formato/minutos-desde (:recebido_em p)) " min)</span></td></tr>"))

(defn lista
  [{:keys [usuario pedidos status contagem msg]}]
  (pagina
   usuario "Pedidos iFood"
   (str (flash mensagens msg)
        "<h2>Pedidos iFood</h2><p class=\"page-description\">Acompanhe cada pedido, da chegada até a entrega.</p>"
        "<section class=\"panel\"><div class=\"panel-heading\"><div><h3>Central de pedidos</h3><p>Filtre por status e abra um pedido para continuar.</p></div>"
        "<form method=\"post\" action=\"/pedidos/simular\" class=\"acoes\">"
        "<button class=\"btn\" type=\"submit\">+ Simular pedido</button>"
        "<a class=\"btn sec\" href=\"/pedidos\">Atualizar</a></form></div>"
        "<div class=\"toolbar\">" (filtros status contagem) "</div>"
        (if (empty? pedidos)
          "<p class=\"empty-state\">Nenhum pedido por aqui. Novos pedidos aparecerão após o recebimento.</p>"
          (str "<div class=\"table-scroll\"><table><thead><tr><th>PEDIDO</th><th>CLIENTE</th><th class=\"num\">TOTAL</th>"
               "<th>STATUS</th><th>RECEBIDO</th></tr></thead><tbody>"
               (str/join "" (map linha pedidos)) "</tbody></table></div>")) "</section>")))

(defn- item
  [i]
  (str "<tr><td>" (h (:nome i)) (if (:produto_id i) "" " <span class=\"usuario\">(sem produto)</span>") "</td>"
       "<td class=\"num\">" (:quantidade i) "</td>"
       "<td class=\"num\">" (h (formato/moeda (:preco_unitario i))) "</td>"
       "<td class=\"num\">" (h (formato/moeda (:total i))) "</td></tr>"))

(defn- botao-acao
  [p acao]
  (str "<form method=\"post\" action=\"/pedidos/" (:id p) "/status\">"
       "<input type=\"hidden\" name=\"acao\" value=\"" acao "\">"
       "<input type=\"hidden\" name=\"de\" value=\"" (h (:status p)) "\">"
       "<button class=\"btn" (if (= acao "cancelar") " perigo" "") "\" type=\"submit\">"
       (str/capitalize acao) "</button></form>"))

(defn detalhe
  [{:keys [usuario pedido msg]}]
  (let [p pedido]
    (pagina
     usuario (str "Pedido #" (:codigo p))
     (str (flash mensagens msg)
          "<h2>Pedido #" (h (:codigo p)) " " (tag (:status p)) "</h2>"
          "<div class=\"detail-card\"><p><strong>Cliente:</strong> " (h (:cliente p)) "<br><strong>Entrega:</strong> " (h (:endereco p))
          "<br><strong>Recebido:</strong> " (h (formato/data-hora (:recebido_em p)))
          "<br><strong>iFood:</strong> <code>" (h (:ifood_id p)) "</code>"
          "</p></div>"
          "<div class=\"panel table-scroll\"><table><thead><tr><th>Item</th><th class=\"num\">Qtd.</th><th class=\"num\">Unitário</th>"
          "<th class=\"num\">Total</th></tr></thead><tbody>"
          (str/join "" (map item (:itens p)))
          "<tr><td colspan=\"3\">Subtotal</td><td class=\"num\">" (h (formato/moeda (:subtotal p))) "</td></tr>"
          "<tr><td colspan=\"3\">Entrega</td><td class=\"num\">" (h (formato/moeda (:taxa_entrega p))) "</td></tr>"
          "<tr><th colspan=\"3\">Total</th><th class=\"num\">" (h (formato/moeda (:total p))) "</th></tr>"
          "</tbody></table></div>"
          "<div class=\"acoes\"><a class=\"btn sec\" href=\"/pedidos\">Voltar</a>"
          (str/join "" (map #(botao-acao p %) (pedido/acoes-possiveis (:status p))))
          "</div>"))))
