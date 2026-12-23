;; padaria.model.relatorio-test — testes unitários de padaria.model.relatorio.
(ns padaria.model.relatorio-test
  (:require [clojure.string :as str]
            [padaria.model.relatorio :as relatorio]
            [padaria.teste :refer [verificar]]))

(defn- testar-periodo []
  (verificar "padrão: últimos 7 dias" {:de "2026-12-03" :ate "2026-12-09"} (relatorio/periodo {} "2026-12-09"))
  (verificar "datas invertidas são trocadas" {:de "2026-12-01" :ate "2026-12-05"}
             (relatorio/periodo {:de "2026-12-05" :ate "2026-12-01"} "2026-12-09"))
  (verificar "data inválida volta ao padrão" {:de "2026-12-03" :ate "2026-12-09"}
             (relatorio/periodo {:de "ontem" :ate "2026-13-01"} "2026-12-09"))
  (verificar "intervalo limitado a 366 dias, contando os dois extremos" "2025-12-08"
             (:de (relatorio/periodo {:de "2020-01-01" :ate "2026-12-08"} "2026-12-09"))))

(defn- testar-series []
  (let [s (relatorio/serie-diaria "2026-11-29" "2026-12-02" [{:dia "2026-11-30" :total "10.00"}]
                                  [{:dia "2026-12-01" :total "5.50"} {:dia "2026-11-30" :total "1.00"}])]
    (verificar "um ponto por dia, atravessando o mês" ["29/11" "30/11" "01/12" "02/12"] (mapv :rotulo s))
    (verificar "zeros nos dias sem venda e soma por dia" ["0.00" "11.00" "5.50" "0.00"] (mapv :total s)))
  (verificar "participação por forma" [["PIX" "75.0"] ["Dinheiro" "25.0"]]
             (mapv (juxt :rotulo :percentual) (relatorio/participacao [{:forma "pix" :total "30.00"} {:forma "dinheiro" :total "10.00"}])))
  (let [h (relatorio/horas [{:hora 5 :n 1 :total "3.00"} {:hora 12 :n 2 :total "9.00"}])]
    (verificar "horas cobrem de 5h a 20h" [5 20] [(:hora (first h)) (:hora (last h))])
    (verificar "hora sem venda tem zero" {:hora 6 :n 0 :total "0.00"} (second h)))
  (verificar "ticket médio" {:faturamento "30.00" :ticket_medio "10.00" :ticket_medio_ifood "0.00"}
             (relatorio/indicadores {:faturamento "30.00" :vendas 3} {:faturamento "0" :pedidos 0})))

(defn- testar-csv []
  (verificar "CSV escapa ; aspas e quebra de linha" "a;\"b;c\";\"diz \"\"oi\"\"\";\"x\ny\"\r\n"
             (relatorio/csv ["a" "b;c" "diz \"oi\"" "x\ny"] []))
  (let [csv (relatorio/csv-vendas [{:id 1 :data "09/12/2026 10:00" :operador "Ana" :forma "pix" :status "PAGA"
                                    :subtotal "18.00" :desconto "1.80" :total "16.20" :itens "2x Pão, 1x Café"}])]
    (verificar "cabeçalho e linha em pt-BR" ["venda;data;operador;forma;status;subtotal;desconto;total;itens"
                                             "1;09/12/2026 10:00;Ana;PIX;PAGA;18,00;1,80;16,20;2x Pão, 1x Café"]
               (str/split-lines csv))))

(defn testar
  "Executa os testes de padaria.model.relatorio."
  []
  (testar-periodo)
  (testar-series)
  (testar-csv))
