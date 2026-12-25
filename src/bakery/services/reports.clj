;; bakery.services.reports — monta os relatórios a partir das consultas
;; (repository.reports) e das regras (model.report). Usado pelo painel,
;; pela página de relatórios e pelo binário bakery-jobs (e-mail diário).
;; `send-summary!` enfileira o resumo por e-mail pela outbox.
(ns bakery.services.reports
  (:require [bakery.db.postgres :as pg]
            [bakery.model.report :as report]
            [bakery.repository.audit :as audit]
            [bakery.repository.stock :as stock]
            [bakery.repository.outbox :as outbox]
            [bakery.repository.reports :as rel]))

(defn period
  "Relatório completo do período [de, ate] (dias locais AAAA-MM-DD)."
  [db from to]
  (let [counter (rel/counter db from to)
        ifood (rel/ifood db from to)]
    {:from from :to to
     :counter counter
     :ifood ifood
     :preorders (rel/preorders db from to)
     :losses (rel/losses db from to)
     :indicators (report/indicators counter ifood)
     :by_method (report/share (rel/by-method db from to))
     :hours (report/hours (rel/by-hour db from to))
     :series (report/daily-series from to (rel/counter-by-day db from to) (rel/ifood-by-day db from to))
     :top (rel/top-products db from to 10)}))

(defn day-summary
  "{:subject :body} do e-mail de resumo do dia `day` para o gerente."
  [db day]
  (let [data (assoc (period db day day) :low_stock (stock/below-minimum db nil))]
    {:subject (str "Resumo do dia " day " — Padaria")
     :body (report/summary-text day data)}))

(defn send-summary!
  "Enfileira para `destination` o resumo do dia `day` e audita. Devolve o assunto."
  [db user destination day]
  (let [{:keys [subject body]} (day-summary db day)]
    (pg/transaction db (fn [tx]
                       (outbox/email! tx destination subject body)
                       (audit/record! tx user "report.summary" nil nil subject)))
    subject))
