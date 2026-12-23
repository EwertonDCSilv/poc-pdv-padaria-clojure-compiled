;; bakery.view.preorders — páginas HTML (sem JavaScript) das encomendas.
(ns bakery.view.preorders
  (:require [clojure.string :as str]
            [bakery.model.preorder :as preorder]
            [bakery.view.components :as c]
            [bakery.view.layout :refer [h page]]))

(def ^:private action-labels
  {"produce" "Iniciar produção" "ready" "Marcar pronta" "deliver" "Entregar ao cliente" "cancel" "Cancelar"})

(defn- lines
  [preorders]
  (map (fn [e] [(str "<a href=\"/preorders/" (:id e) "\">#" (:id e) "</a>")
                (h (subs (str (:local_pickup e) "T00:00") 11 16)) (h (:customer e)) (h (:description e))
                (c/currency (:value e)) (c/currency (:balance e)) (c/tag (:status e))])
       preorders))

(def ^:private headers ["ENCOMENDA" "HORA" "CLIENTE" "DESCRIÇÃO" "VALOR" "A RECEBER" "STATUS"])

(defn agenda
  "Agenda por dia, ou lista filtrada por status."
  [user {:keys [agenda listing status valid_statuses message alert]}]
  (page user "Encomendas"
          (str (c/notice message alert)
               (c/header "Encomendas" "Bolos, tortas e salgados com dia e hora para retirar.")
               "<p class=\"actions\">" (c/link "/preorders/new" "+ Nova encomenda" "")
               (c/link "/preorders" "Agenda")
               (str/join "" (map #(c/link (str "/preorders?status=" %) (get preorder/status-labels % %) (if (= % status) "" "sec")) valid_statuses))
               "</p>"
               (if (seq status)
                 (c/panel (get preorder/status-labels status status) (c/table headers (lines listing) "Nenhuma encomenda neste status."))
                 (if (empty? agenda)
                   "<p class=\"empty-state\">Nenhuma encomenda em aberto.</p>"
                   (str/join "" (map (fn [d] (c/panel (str (:label d) " — " (:day d))
                                                       (c/table headers (lines (:preorders d)))))
                                     agenda)))))))

(defn form-page
  "Formulário de nova encomenda."
  [user {:keys [fields errors]}]
  (let [field (fn [k label attrs] (c/field {:name (name k) :label label :value (get fields k) :error (get errors k) :attrs attrs}))]
    (page user "Nova encomenda"
            (str (c/header "Nova encomenda" "Registre o pedido, o sinal e quando o cliente vem buscar.")
                 (c/form-post "/preorders"
                              (str (field :customer "Cliente" "required maxlength=\"120\"")
                                   (field :phone "Telefone" "required inputmode=\"tel\"")
                                   (field :email "E-mail (opcional, para avisos)" "type=\"email\"")
                                   (field :description "O que vai ser feito" "required maxlength=\"500\"")
                                   (field :value "Valor total (R$)" "required inputmode=\"decimal\"")
                                   (field :deposit "Sinal pago (R$)" "inputmode=\"decimal\"")
                                   (c/field {:name "date" :label "Data de retirada" :kind "date" :value (:date fields) :error (:date errors)})
                                   (c/field {:name "hour" :label "Hora" :kind "time" :value (:hour fields)})
                                   (field :note "Observação" "maxlength=\"300\"")
                                   "<p class=\"actions\">" (c/button "Salvar") (c/link "/preorders" "Cancelar") "</p>")
                              nil "form-card")))))

(defn detail
  "Página de uma encomenda com as ações possíveis."
  [user {e :preorder :keys [message alert]}]
  (page user (str "Encomenda #" (:id e))
          (str (c/notice message alert)
               "<h2>Encomenda #" (:id e) " " (c/tag (:status e)) "</h2>"
               "<div class=\"detail-card\"><p><strong>Cliente:</strong> " (h (:customer e))
               "<br><strong>Telefone:</strong> " (h (:phone e))
               (if (:email e) (str "<br><strong>E-mail:</strong> " (h (:email e))) "")
               "<br><strong>Retirada:</strong> " (h (:pickup_text e))
               "<br><strong>Pedido:</strong> " (h (:description e))
               (if (:note e) (str "<br><strong>Observação:</strong> " (h (:note e))) "")
               "</p><p><strong>Valor:</strong> " (c/currency (:value e)) " · <strong>Sinal:</strong> " (c/currency (:deposit e))
               " · <strong>A receber:</strong> " (c/currency (:balance e)) "</p></div>"
               "<div class=\"actions\">" (c/link "/preorders" "Voltar")
               (str/join "" (map (fn [a] (c/form-post (str "/preorders/" (:id e) "/status")
                                                      (str (c/hidden "action" a) (c/hidden "from" (:status e))
                                                           (c/button (get action-labels a) (if (= a "cancel") "danger" "")))
                                                      (when (= a "cancel") "Cancelar esta encomenda?")))
                                 (:actions e)))
               "</div>")))
