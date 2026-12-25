;; bakery.controller.management — painel do dia, relatórios (com CSV e resumo por
;; e-mail), trilha de auditoria e troca da própria senha (HTTP). Os dados e as
;; gravações vêm de bakery.services.dashboard, .relatorios e .usuarios.
(ns bakery.controller.management
  (:require [bakery.controller.users :as users]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.report :as report]
            [bakery.repository.audit :as audit]
            [bakery.repository.reports :as rel]
            [bakery.services.dashboard :as dashboard]
            [bakery.services.reports :as reports]
            [bakery.services.users :as service-users]
            [bakery.view.management :as view]))

(def messages
  {"summary" "Resumo do dia enfileirado; o bakery-jobs envia o e-mail ao gerente."
   "password" "Senha alterada. As outras sessões da sua conta foram encerradas."})

(defn- with-message
  [data req]
  (let [m (get-in req [:query :msg])]
    (assoc data :msg m :message (get messages m))))

(defn dashboard
  "GET /dashboard — o dia da padaria num relance."
  [req]
  (let [data (dashboard/data (:db req) (:user req) (format/today))]
    (resp/page req 200 "dashboard" data #(view/dashboard (:user req) data))))

(defn reports
  "GET /reports?from=&to= (admin)"
  [req]
  (let [{:keys [from to]} (report/period (:query req) (format/today))
        data (with-message (reports/period (:db req) from to) req)]
    (resp/page req 200 "reports" data #(view/reports (:user req) data))))

(defn sales-csv
  "GET /reports/sales.csv?from=&to= (admin) — download para planilha."
  [req]
  (let [{:keys [from to]} (report/period (:query req) (format/today))]
    {:status 200
     :headers {:content-type "text/csv; charset=utf-8"
               :content-disposition (str "attachment; filename=\"sales-" from "-a-" to ".csv\"")
               :cache-control "no-store"}
     :body (report/sales-csv (rel/detailed-sales (:db req) from to))}))

(defn send-summary
  "POST /reports/summary (admin) — enfileira o resumo de hoje por e-mail."
  [req]
  (reports/send-summary! (:db req) (:user req) (:manager-email (:config req)) (format/today))
  (resp/redirect "/reports?msg=summary"))

(defn audit
  "GET /audit?action=&user= (admin)"
  [req]
  (let [filter {:action (get-in req [:query :action] "") :user (get-in req [:query :user] "")}
        data (assoc filter :records (audit/list-all (:db req) filter) :actions (audit/actions (:db req)))]
    (resp/page req 200 "audit" data #(view/audit (:user req) data))))

(defn- account-page
  [req status extra]
  (let [data (with-message (merge {:account (select-keys (:user req) [:name :email :role]) :errors {}} extra) req)]
    (resp/page req status "account" data #(view/account (:user req) data))))

(defn account
  "GET /account"
  [req]
  (account-page req 200 {}))

(defn change-password
  "POST /account/password (current, new, confirmation)"
  [req]
  (let [r (service-users/change-password! (:db req) (:user req) (:form req)
                                          (get-in req [:cookies users/session-cookie]))]
    (if (= :changed r)
      (resp/redirect "/account?msg=password")
      (account-page req 422 {:errors (:errors r)}))))
