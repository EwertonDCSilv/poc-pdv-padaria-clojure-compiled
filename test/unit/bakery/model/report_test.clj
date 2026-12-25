;; bakery.model.report-test — testes unitários de bakery.model.report.
(ns bakery.model.report-test
  (:require [clojure.string :as str]
            [bakery.model.report :as report]
            [bakery.test-support :refer [check]]))

(defn- test-period []
  (check "padrão: últimos 7 dias" {:from "2026-12-03" :to "2026-12-09"} (report/period {} "2026-12-09"))
  (check "datas invertidas são trocadas" {:from "2026-12-01" :to "2026-12-05"}
             (report/period {:from "2026-12-05" :to "2026-12-01"} "2026-12-09"))
  (check "data inválida volta ao padrão" {:from "2026-12-03" :to "2026-12-09"}
             (report/period {:from "yesterday" :to "2026-13-01"} "2026-12-09"))
  (check "intervalo limitado a 366 dias, contando os dois extremos" "2025-12-08"
             (:from (report/period {:from "2020-01-01" :to "2026-12-08"} "2026-12-09"))))

(defn- test-series []
  (let [s (report/daily-series "2026-11-29" "2026-12-02" [{:day "2026-11-30" :total "10.00"}]
                                  [{:day "2026-12-01" :total "5.50"} {:day "2026-11-30" :total "1.00"}])]
    (check "um ponto por dia, atravessando o mês" ["29/11" "30/11" "01/12" "02/12"] (mapv :label s))
    (check "zeros nos dias sem venda e soma por dia" ["0.00" "11.00" "5.50" "0.00"] (mapv :total s)))
  (check "participação por forma" [["PIX" "75.0"] ["Dinheiro" "25.0"]]
             (mapv (juxt :label :percent) (report/share [{:method "pix" :total "30.00"} {:method "cash" :total "10.00"}])))
  (let [h (report/hours [{:hour 5 :n 1 :total "3.00"} {:hour 12 :n 2 :total "9.00"}])]
    (check "horas cobrem de 5h a 20h" [5 20] [(:hour (first h)) (:hour (last h))])
    (check "hora sem venda tem zero" {:hour 6 :n 0 :total "0.00"} (second h)))
  (check "ticket médio" {:revenue "30.00" :average_ticket "10.00" :ifood_average_ticket "0.00"}
             (report/indicators {:revenue "30.00" :sales 3} {:revenue "0" :orders 0})))

(defn- test-csv []
  (check "CSV escapa ; aspas e quebra de linha" "a;\"b;c\";\"diz \"\"oi\"\"\";\"x\ny\"\r\n"
             (report/csv ["a" "b;c" "diz \"oi\"" "x\ny"] []))
  (let [csv (report/sales-csv [{:id 1 :date "09/12/2026 10:00" :operator "Ana" :method "pix" :status "PAID"
                                    :subtotal "18.00" :discount "1.80" :total "16.20" :items "2x Pão, 1x Café"}])]
    (check "cabeçalho e linha em pt-BR" ["venda;data;operador;forma;status;subtotal;desconto;total;itens"
                                             "1;09/12/2026 10:00;Ana;PIX;PAGA;18,00;1,80;16,20;2x Pão, 1x Café"]
               (str/split-lines csv))))

(defn run-tests
  "Executa os testes de bakery.model.report."
  []
  (test-period)
  (test-series)
  (test-csv))
