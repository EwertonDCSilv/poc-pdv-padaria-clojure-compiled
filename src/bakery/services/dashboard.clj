;; bakery.services.dashboard — o dia da padaria num relance: vendas do balcão e
;; do iFood, lojas, caixas, encomendas, reposição e mais vendidos.
(ns bakery.services.dashboard
  (:require [bakery.db.postgres :as pg]
            [bakery.util.format :as format]
            [bakery.model.report :as report]
            [bakery.model.user :as user]
            [bakery.repository.register :as register]
            [bakery.repository.preorders :as preorders]
            [bakery.repository.stock :as stock]
            [bakery.repository.stores :as stores]
            [bakery.repository.outbox :as outbox]
            [bakery.repository.reports :as rel]))

(defn- top-30-days
  "Mais vendidos dos últimos 30 dias, em cache por 60 s (consulta pesada)."
  [db today]
  (pg/with-cache db [:top-30 today] 60000 #(rel/top-products db (format/add-days today -29) today 5)))

(defn data
  "Dados do painel de `today` para o usuário `u` da sessão. A reposição é a da
  loja da sessão, ou a da rede inteira para o admin, que também vê a outbox."
  [db u today]
  (let [counter (rel/counter db today today)
        ifood (rel/ifood db today today)
        admin (user/admin? u)]
    {:today today
     :today_text (format/long-date today)
     :counter counter
     :ifood ifood
     :indicators (report/indicators counter ifood)
     :register (when-let [t (:terminal_id u)] (register/opened db t))
     :open_registers (register/open db)
     :stores (stores/sales-today db)
     :orders_in_progress (rel/orders-in-progress db)
     :preorders_today (preorders/of-day db today)
     :preorders_tomorrow (preorders/of-day db (format/add-days today 1))
     :low_stock (stock/below-minimum db (when-not admin (:current_store_id u)))
     :top (top-30-days db today)
     :outbox (when admin (outbox/status db))}))
