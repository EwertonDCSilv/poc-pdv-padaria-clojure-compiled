;; padaria.model.relatorio — período, séries, participação, CSV e o texto do
;; resumo diário. Recebe as linhas do repositório e devolve dados prontos
;; para o React, a view HTML, o CSV e o e-mail.
(ns padaria.model.relatorio
  (:require [clojure.string :as str]
            [padaria.util.dinheiro :as d]
            [padaria.util.formato :as formato]
            [padaria.model.encomenda :as encomenda]
            [padaria.model.venda :as venda]))

(def ^:private max-dias 366)

(defn periodo
  "Período [de, ate] da query (?de=&ate=, AAAA-MM-DD). Padrão: os últimos 7
  dias até `hoje`. Datas invertidas são trocadas; o intervalo é limitado a
  366 dias contados de `ate`."
  [{:keys [de ate]} hoje]
  (let [ate (if (encomenda/data-valida? ate) ate hoje)
        de (if (encomenda/data-valida? de) de (formato/somar-dias ate -6))
        [de ate] (if (pos? (compare de ate)) [ate de] [de ate])
        limite (formato/somar-dias ate (- (dec max-dias)))]
    {:de (if (neg? (compare de limite)) limite de) :ate ate}))

(defn serie-diaria
  "Um ponto por dia de `de` a `ate`, com balcão, iFood e total (zero nos dias
  sem venda). As linhas de entrada têm {:dia :total}."
  [de ate balcao ifood]
  (let [por-dia (fn [linhas] (reduce (fn [m {:keys [dia total]}] (assoc m dia total)) {} linhas))
        b (por-dia balcao)
        i (por-dia ifood)]
    (loop [dia de acc []]
      (if (pos? (compare dia ate))
        acc
        (let [vb (get b dia d/zero) vi (get i dia d/zero)]
          (recur (formato/somar-dias dia 1)
                 (conj acc {:dia dia :rotulo (str (subs dia 8 10) "/" (subs dia 5 7))
                            :balcao vb :ifood vi :total (d/somar vb vi)})))))))

(defn participacao
  "Linhas por forma de pagamento com rótulo e % do faturamento."
  [por-forma]
  (let [total (apply d/somar (map :total por-forma))]
    (mapv #(assoc % :rotulo (get venda/nomes-formas (:forma %) (:forma %))
                  :percentual (d/percentual (:total %) total))
          por-forma)))

(defn horas
  "Vendas por hora, com zeros, cobrindo ao menos 6h-20h."
  [por-hora]
  (let [m (reduce (fn [acc {:keys [hora n total]}] (assoc acc hora {:n n :total total})) {} por-hora)
        horas (keys m)
        inicio (apply min 6 horas)
        fim (apply max 20 horas)]
    (mapv (fn [h] (merge {:hora h :n 0 :total d/zero} (get m h))) (range inicio (inc fim)))))

(defn indicadores
  "KPIs do período a partir dos totais do balcão, iFood e encomendas."
  [balcao ifood]
  {:faturamento (d/somar (:faturamento balcao) (:faturamento ifood))
   :ticket_medio (d/dividir (:faturamento balcao) (:vendas balcao))
   :ticket_medio_ifood (d/dividir (:faturamento ifood) (:pedidos ifood))})

;; ------------------------------------------------------------------ CSV

(defn- celula
  "Escapa uma célula CSV (separador ';'): aspas quando há ; \" ou quebra."
  [v]
  (let [s (str v)]
    (if (re-find #"[;\"\n\r]" s)
      (str "\"" (str/replace s "\"" "\"\"") "\"")
      s)))

(defn csv
  "Texto CSV (separador ';', decimal com vírgula, para planilhas pt-BR)."
  [cabecalho linhas]
  (str (str/join "\r\n" (map #(str/join ";" (map celula %)) (cons cabecalho linhas))) "\r\n"))

(defn csv-vendas
  [vendas]
  (csv ["venda" "data" "operador" "forma" "status" "subtotal" "desconto" "total" "itens"]
       (map (fn [v] [(:id v) (:data v) (:operador v) (get venda/nomes-formas (:forma v) (:forma v)) (:status v)
                     (d/decimal-br (:subtotal v)) (d/decimal-br (:desconto v)) (d/decimal-br (:total v)) (:itens v)])
            vendas)))

;; -------------------------------------------------------- resumo por e-mail

(defn resumo-texto
  "Corpo do e-mail de resumo do dia para o gerente."
  [dia {:keys [balcao ifood encomendas perdas por_forma top estoque_baixo]}]
  (str/join "\n"
            (concat
             [(str "Resumo de " (formato/data-hora-local (str dia "T00:00")))
              ""
              (str "Balcão: " (:vendas balcao) " vendas, " (formato/moeda (:faturamento balcao))
                   " (ticket médio " (formato/moeda (d/dividir (:faturamento balcao) (:vendas balcao))) ")")
              (str "Cancelamentos no balcão: " (:canceladas balcao) " (" (formato/moeda (:valor_cancelado balcao)) ")")
              (str "iFood: " (:pedidos ifood) " pedidos, " (formato/moeda (:faturamento ifood)))
              (str "Encomendas registradas: " (:encomendas encomendas) ", sinais " (formato/moeda (:sinais encomendas)))
              (str "Perdas: " (:unidades perdas) " unidades (" (formato/moeda (:valor perdas)) ")")
              ""
              "Por forma de pagamento:"]
             (map #(str "  " (:rotulo %) ": " (formato/moeda (:total %)) " (" (:percentual %) "%)") por_forma)
             ["" "Mais vendidos:"]
             (map-indexed (fn [i p] (str "  " (inc i) ". " (:nome p) " — " (:quantidade p) " un., "
                                         (formato/moeda (:faturamento p))))
                          top)
             ["" (if (empty? estoque_baixo) "Estoque: nenhum produto abaixo do mínimo." "Estoque abaixo do mínimo:")]
             (map #(str "  " (:loja %) " · " (:nome %) ": " (:estoque %) " (mínimo " (:estoque_minimo %) ")") estoque_baixo))))
