;; bakery.model.report — período, séries, participação, CSV e o texto do
;; resumo diário. Recebe as linhas do repositório e devolve dados prontos
;; para o React, a view HTML, o CSV e o e-mail.
(ns bakery.model.report
  (:require [clojure.string :as str]
            [bakery.util.money :as d]
            [bakery.util.format :as format]
            [bakery.model.preorder :as preorder]
            [bakery.model.sale :as sale]))

(def ^:private max-days 366)

(defn period
  "Período [from, to] da query (?from=&to=, AAAA-MM-DD). Padrão: os últimos 7
  dias até `today`. Datas invertidas são trocadas; o intervalo é limitado a
  366 dias contados de `to`."
  [{:keys [from to]} today]
  (let [to (if (preorder/valid-date? to) to today)
        from (if (preorder/valid-date? from) from (format/add-days to -6))
        [from to] (if (pos? (compare from to)) [to from] [from to])
        limit (format/add-days to (- (dec max-days)))]
    {:from (if (neg? (compare from limit)) limit from) :to to}))

(defn daily-series
  "Um ponto por dia de `from` a `to`, com balcão, iFood e total (zero nos dias
  sem venda). As linhas de entrada têm {:day :total}."
  [from to counter ifood]
  (let [by-day (fn [lines] (reduce (fn [m {:keys [day total]}] (assoc m day total)) {} lines))
        b (by-day counter)
        i (by-day ifood)]
    (loop [day from acc []]
      (if (pos? (compare day to))
        acc
        (let [vb (get b day d/zero) vi (get i day d/zero)]
          (recur (format/add-days day 1)
                 (conj acc {:day day :label (str (subs day 8 10) "/" (subs day 5 7))
                            :counter vb :ifood vi :total (d/add vb vi)})))))))

(defn share
  "Linhas por forma de pagamento com rótulo e % do faturamento."
  [by-method]
  (let [total (apply d/add (map :total by-method))]
    (mapv #(assoc % :label (get sale/method-names (:method %) (:method %))
                  :percent (d/percent (:total %) total))
          by-method)))

(defn hours
  "Vendas por hora, com zeros, cobrindo ao menos 6h-20h."
  [by-hour]
  (let [m (reduce (fn [acc {:keys [hour n total]}] (assoc acc hour {:n n :total total})) {} by-hour)
        hours (keys m)
        start (apply min 6 hours)
        end (apply max 20 hours)]
    (mapv (fn [h] (merge {:hour h :n 0 :total d/zero} (get m h))) (range start (inc end)))))

(defn indicators
  "KPIs do período a partir dos totais do balcão, iFood e encomendas."
  [counter ifood]
  {:revenue (d/add (:revenue counter) (:revenue ifood))
   :average_ticket (d/divide (:revenue counter) (:sales counter))
   :ifood_average_ticket (d/divide (:revenue ifood) (:orders ifood))})

;; ------------------------------------------------------------------ CSV

(defn- cell
  "Escapa uma célula CSV (separador ';'): aspas quando há ; \" ou quebra."
  [v]
  (let [s (str v)]
    (if (re-find #"[;\"\n\r]" s)
      (str "\"" (str/replace s "\"" "\"\"") "\"")
      s)))

(defn csv
  "Texto CSV (separador ';', decimal com vírgula, para planilhas pt-BR)."
  [header lines]
  (str (str/join "\r\n" (map #(str/join ";" (map cell %)) (cons header lines))) "\r\n"))

(defn sales-csv
  [sales]
  (csv ["venda" "data" "operador" "forma" "status" "subtotal" "desconto" "total" "itens"]
       (map (fn [v] [(:id v) (:date v) (:operator v) (get sale/method-names (:method v) (:method v)) (get sale/status-labels (:status v) (:status v))
                     (d/decimal-br (:subtotal v)) (d/decimal-br (:discount v)) (d/decimal-br (:total v)) (:items v)])
            sales)))

;; -------------------------------------------------------- resumo por e-mail

(defn summary-text
  "Corpo do e-mail de resumo do dia para o gerente."
  [day {:keys [counter ifood preorders losses by_method top low_stock]}]
  (str/join "\n"
            (concat
             [(str "Resumo de " (format/local-date-time (str day "T00:00")))
              ""
              (str "Balcão: " (:sales counter) " vendas, " (format/currency (:revenue counter))
                   " (ticket médio " (format/currency (d/divide (:revenue counter) (:sales counter))) ")")
              (str "Cancelamentos no balcão: " (:cancelled counter) " (" (format/currency (:cancelled_value counter)) ")")
              (str "iFood: " (:orders ifood) " pedidos, " (format/currency (:revenue ifood)))
              (str "Encomendas registradas: " (:preorders preorders) ", sinais " (format/currency (:deposits preorders)))
              (str "Perdas: " (:units losses) " unidades (" (format/currency (:value losses)) ")")
              ""
              "Por forma de pagamento:"]
             (map #(str "  " (:label %) ": " (format/currency (:total %)) " (" (:percent %) "%)") by_method)
             ["" "Mais vendidos:"]
             (map-indexed (fn [i p] (str "  " (inc i) ". " (:name p) " — " (:quantity p) " un., "
                                         (format/currency (:revenue p))))
                          top)
             ["" (if (empty? low_stock) "Estoque: nenhum produto abaixo do mínimo." "Estoque abaixo do mínimo:")]
             (map #(str "  " (:store %) " · " (:name %) ": " (:stock %) " (mínimo " (:minimum_stock %) ")") low_stock))))
