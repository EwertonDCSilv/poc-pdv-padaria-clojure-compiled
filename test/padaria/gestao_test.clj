;; padaria.gestao-test — relatórios, CSV, cache TTL, outbox, migrações e
;; lançamentos de estoque.
(ns padaria.gestao-test
  (:require [clojure.string :as str]
            [padaria.cache :as cache]
            [padaria.db.migracoes :as migracoes]
            [padaria.model.produto :as produto]
            [padaria.model.relatorio :as relatorio]
            [padaria.repository.outbox :as outbox]
            [padaria.teste :refer [verificar]])
  (:import (java.nio.file Files FileSystems)))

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

(defn- testar-cache []
  (let [k (cache/chave "teste" [:produtos "pão"] "1")]
    (verificar "chave Redis SHA-256 é determinística e limitada" [70 true false]
               [(count k) (= k (cache/chave "teste" [:produtos "pão"] "1"))
                (= k (cache/chave "teste" [:produtos "pão"] "2"))]))
  (let [r1 (cache/consultar {} :k 1000 500 (fn [] :v1))
        r2 (cache/consultar (:cache r1) :k 1400 500 (fn [] :v2))
        r3 (cache/consultar (:cache r1) :k 1500 500 (fn [] :v3))]
    (verificar "primeira consulta calcula" [:v1 true] [(:valor r1) (:novo? r1)])
    (verificar "dentro do prazo reaproveita" [:v1 false] [(:valor r2) (:novo? r2)])
    (verificar "vencido recalcula" [:v3 true] [(:valor r3) (:novo? r3)])))

(defn- versoes-dos-arquivos
  "Versões dos V<n>__*.sql de `dir`, em ordem. DirectoryStream + iterator: a
  ponte não converte arrays nem coleções Java em seq. O Path vem de
  FileSystems/getPath: `(.toPath (File. dir))` devolve um objeto nativo que a
  ponte não passa à JVM (LIMITACOES.md, seção 5)."
  [dir]
  (with-open [ds (Files/newDirectoryStream (.getPath (FileSystems/getDefault) dir (into-array String [])))]
    (let [it (.iterator ds)]
      (loop [acc []]
        (if (.hasNext it)
          (let [nome (str (.getFileName (.next it)))
                m (re-matches #"V(\d+)__.+\.sql" nome)]
            (recur (if m (conj acc (Long/parseLong (second m))) acc)))
          (vec (sort acc)))))))

(defn- testar-outbox-e-migracoes []
  (verificar "recuo exponencial limitado a 5 min" [2 4 64 300 300] (mapv outbox/espera-segundos [1 2 6 9 50]))
  (let [versoes (versoes-dos-arquivos (migracoes/local))]
    (verificar "arquivos V1..Vn contíguos e sem repetição" (vec (range 1 (inc (count versoes)))) versoes)
    (verificar "versao-atual acompanha o último arquivo" migracoes/versao-atual (last versoes))))

(defn- testar-movimentos []
  (verificar "perda sai com sinal negativo" {:movimento {:tipo "perda" :quantidade -3 :motivo "queimou"}}
             (produto/validar-movimento {:tipo "perda" :quantidade "3" :motivo " queimou "}))
  (verificar "ajuste aceita sinal" -2 (get-in (produto/validar-movimento {:tipo "ajuste" :quantidade "-2" :motivo "inventário"}) [:movimento :quantidade]))
  (verificar "entrada não aceita negativo, zero nem sem motivo" [true true true true]
             (mapv #(contains? (produto/validar-movimento %) :erro)
                   [{:tipo "entrada" :quantidade "-1" :motivo "x"} {:tipo "entrada" :quantidade "0" :motivo "x"}
                    {:tipo "entrada" :quantidade "5" :motivo " "} {:tipo "venda" :quantidade "5" :motivo "x"}]))
  (verificar "estoque baixo usa o mínimo do produto" [true false true]
             [(produto/estoque-baixo? {:estoque 4 :estoque_minimo 5}) (produto/estoque-baixo? {:estoque 5 :estoque_minimo 5})
              (produto/estoque-baixo? {:estoque 9})]))

(defn testar
  "Executa os casos de gestão."
  []
  (testar-periodo)
  (testar-series)
  (testar-csv)
  (testar-cache)
  (testar-outbox-e-migracoes)
  (testar-movimentos))
