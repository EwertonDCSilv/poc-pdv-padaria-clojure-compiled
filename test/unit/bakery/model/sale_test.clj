;; bakery.model.sale-test — testes unitários de bakery.model.sale.
(ns bakery.model.sale-test
  (:require [clojure.string :as str]
            [bakery.model.sale :as sale]
            [bakery.test-support :refer [check]]))

(def ^:private catalog
  {1 {:id 1 :name "Pão francês" :price "0.90" :stock 100}
   2 {:id 2 :name "Café" :price "5.00" :stock 10}})

(def ^:private network-catalog
  {1 {:id 1 :name "Pão francês" :category "Pães" :price "0.90" :stock 100}
   2 {:id 2 :name "Café" :category "Bebidas" :price "5.00" :stock 10}
   3 {:id 3 :name "Sonho" :category "Doces" :price "4.00" :stock 20}})

(def ^:private buy3-pay2
  {:name "Leve 3 sonhos, pague 2" :kind "buy_x_pay_y" :product_id 3 :buy 3 :pay 2})

(def ^:private end-of-day-breads
  {:name "Pão do fim do dia" :kind "hours" :category "Pães" :percent "30.00" :start_hour 18 :end_hour 20})

(defn- test-items []
  (check "quantidades dos campos q_<id>" {1 10 2 2}
             (sale/quantities {:q_1 "10" :q_2 " 2 " :q_3 "0" :q_4 "x" :method "pix" :q_ "1"}))
  (check "desconto em valor e percentual" [{:value "2.00"} {:value "1.80"} {:value "0.00"}]
             [(sale/discount "2,00" "18.00") (sale/discount "10%" "18.00") (sale/discount "" "18.00")])
  (check "desconto maior que o subtotal é erro" true
             (contains? (sale/discount "20" "18.00") :error)))

(defn- test-settlement []
  (let [r (sale/build {:q_1 "10" :q_2 "2" :discount "10%" :method "cash" :received "50"} catalog)]
    (check "dinheiro calcula total e troco"
               {:subtotal "19.00" :discount "1.90" :total "17.10" :status "PAID" :received "50.00" :change_due "32.90"}
               (select-keys (:sale r) [:subtotal :discount :total :status :received :change_due]))
    (check "preço vem do catálogo, não do formulário" "0.90" (get-in r [:sale :items 0 :unit_price])))
  (check "dinheiro sem valor recebido assume o exato" "0.00"
             (get-in (sale/build {:q_2 "1" :method "cash" :received ""} catalog) [:sale :change_due]))
  (check "PIX fica pendente" "PENDING" (get-in (sale/build {:q_2 "1" :method "pix"} catalog) [:sale :status]))
  (check "cartão entra como pago" ["PAID" "PAID"]
             [(get-in (sale/build {:q_2 "1" :method "debit"} catalog) [:sale :status])
              (get-in (sale/build {:q_2 "1" :method "credit"} catalog) [:sale :status])])
  (check "recebido menor que o total" {:received "O valor recebido é menor que o total."}
             (:errors (sale/build {:q_2 "1" :method "cash" :received "4"} catalog)))
  (check "sem itens e sem forma" #{:items :method}
             (into #{} (keys (:errors (sale/build {:method "cheque"} catalog)))))
  (check "produto fora do catálogo" true
             (str/includes? (get-in (sale/build {:q_99 "1" :method "pix"} catalog) [:errors :items]) "catálogo")))

(defn- test-closing []
  (let [f (sale/closing {:cash_float "100" :totals [{:method "cash" :n 2 :total "30.00"} {:method "pix" :n 1 :total "7.00"}]
                             :movements [{:kind "withdrawal" :value "20.00"} {:kind "deposit" :value "5.00"}]
                             :counted "112.50"})]
    (check "esperado = fundo + dinheiro + suprimentos - sangrias" "115.00" (:expected_cash f))
    (check "diferença negativa é falta" "-2.50" (:difference f))
    (check "total vendido soma todas as formas" "37.00" (:total_sales f))
    (check "todas as formas aparecem, com zero" [["cash" 2] ["debit" 0] ["credit" 0] ["pix" 1]]
               (mapv (juxt :method :n) (:payment_methods f))))
  (check "sem contagem não há diferença" false
             (contains? (sale/closing {:cash_float "0" :totals [] :movements []}) :difference)))

(defn- test-application []
  (let [r (sale/build {:q_1 "10" :q_3 "7" :method "debit"} network-catalog
                        {:promotions [buy3-pay2 end-of-day-breads] :day "2026-12-10" :hour 19})
        v (:sale r)]
    (check "leve 3 pague 2 com 7 sonhos dá 2 de graça" ["8.00" "Leve 3 sonhos, pague 2"]
               [(get-in v [:items 1 :discount]) (get-in v [:items 1 :promotion])])
    (check "30% nos pães às 19h" ["2.70" "Pão do fim do dia"]
               [(get-in v [:items 0 :discount]) (get-in v [:items 0 :promotion])])
    (check "totais com promoções" {:subtotal "37.00" :promotion_discount "10.70" :discount "0.00" :total "26.30"}
               (select-keys v [:subtotal :promotion_discount :discount :total])))
  (let [v (:sale (sale/build {:q_1 "10" :discount "10%" :method "debit"} network-catalog
                                {:promotions [end-of-day-breads] :day "2026-12-10" :hour 12}))]
    (check "fora do horário não há promoção; desconto manual segue" ["0.00" "0.90" "8.10"]
               [(:promotion_discount v) (:discount v) (:total v)]))
  (let [promo-all {:name "Tudo 10%" :kind "hours" :percent "10" :start_hour 0 :end_hour 24}
        v (:sale (sale/build {:q_3 "3" :method "debit"} network-catalog
                                {:promotions [promo-all buy3-pay2] :day "2026-12-10" :hour 8}))]
    (check "item recebe só a promoção de maior desconto" ["4.00" "Leve 3 sonhos, pague 2"]
               [(get-in v [:items 0 :discount]) (get-in v [:items 0 :promotion])]))
  (check "desconto manual incide sobre o valor já com promoção" true
             (contains? (:errors (sale/build {:q_3 "3" :discount "12" :method "debit"} network-catalog
                                              {:promotions [buy3-pay2] :day "2026-12-10" :hour 8}))
                        :discount)))

(defn- test-receipt-cpf []
  (check "CPF na nota fica só com dígitos" "52998224725"
             (get-in (sale/build {:q_2 "1" :method "pix" :cpf "529.982.247-25"} network-catalog) [:sale :cpf]))
  (check "sem CPF a venda segue" nil
             (get-in (sale/build {:q_2 "1" :method "pix" :cpf " "} network-catalog) [:sale :cpf]))
  (check "CPF inválido é erro do campo" "CPF inválido: confira os 11 dígitos."
             (get-in (sale/build {:q_2 "1" :method "pix" :cpf "123.456.789-00"} network-catalog) [:errors :cpf])))

(defn run-tests
  "Executa os testes de bakery.model.sale."
  []
  (test-items)
  (test-settlement)
  (test-closing)
  (test-application)
  (test-receipt-cpf))
