;; bakery.controller.management — painel do dia, relatórios (com CSV e resumo
;; por e-mail), trilha de auditoria, troca da própria senha e os valores de
;; domínio que o frontend oferece nos formulários (HTTP). Os dados e as
;; gravações vêm de bakery.services.dashboard, .reports e .users.
(ns bakery.controller.management
  (:require [bakery.controller.session :as session]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.order :as order]
            [bakery.model.preorder :as preorder]
            [bakery.model.product :as product]
            [bakery.model.promotion :as promotion]
            [bakery.model.report :as report]
            [bakery.model.sale :as sale]
            [bakery.model.store :as store]
            [bakery.model.user :as user]
            [bakery.repository.audit :as audit]
            [bakery.repository.reports :as rel]
            [bakery.services.dashboard :as dashboard]
            [bakery.services.reports :as reports]
            [bakery.services.users :as service-users]))

(defn options
  "GET /api/options — valores aceitos pelos models, na ordem de exibição. Os
  rótulos são do frontend."
  [_req]
  (resp/ok {:categories product/categories
            :movement_kinds (mapv first product/movement-kinds)
            :default_minimum_stock product/default-minimum
            :payment_methods (mapv first sale/payment-methods)
            :promotion_kinds (mapv first promotion/kinds)
            :roles user/roles
            :timezones (mapv first store/timezones)
            :order_statuses order/valid-statuses
            :preorder_statuses preorder/valid-statuses}))

(defn dashboard
  "GET /api/dashboard — o dia da padaria num relance."
  [req]
  (resp/ok (dissoc (dashboard/data (:db req) (:user req) (format/today)) :today_text)))

(defn reports
  "GET /api/reports?from=&to= (admin)"
  [req]
  (let [{:keys [from to]} (report/period (:query req) (format/today))]
    (resp/ok (reports/period (:db req) from to))))

(defn sales-csv
  "GET /api/reports/sales.csv?from=&to= (admin) — download para planilha."
  [req]
  (let [{:keys [from to]} (report/period (:query req) (format/today))]
    {:status 200
     :headers {:content-type "text/csv; charset=utf-8"
               :content-disposition (str "attachment; filename=\"sales-" from "-a-" to ".csv\"")
               :cache-control "no-store"}
     :body (report/sales-csv (rel/detailed-sales (:db req) from to))}))

(defn send-summary
  "POST /api/reports/summary (admin) — enfileira o resumo de hoje por
  e-mail; o bakery-jobs o envia (202)."
  [req]
  (reports/send-summary! (:db req) (:user req) (:manager-email (:config req)) (format/today))
  (resp/accepted))

(defn audit
  "GET /api/audit?action=&user= (admin) — os últimos registros e as áreas
  existentes para o filtro."
  [req]
  (let [filter {:action (get-in req [:query :action] "") :user (get-in req [:query :user] "")}]
    (resp/ok (assoc filter :records (audit/list-all (:db req) filter) :actions (audit/actions (:db req))))))

(defn change-password
  "PUT /api/account/password {current, new, confirmation} — 204 e encerra as
  outras sessões da conta; 422 com erros de campo."
  [req]
  (let [r (service-users/change-password! (:db req) (:user req) (:input req) (session/token req))]
    (if (= :changed r)
      (resp/no-content)
      (resp/invalid (:errors r)))))
