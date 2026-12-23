;; bakery.model.product-test — testes unitários de bakery.model.product.
(ns bakery.model.product-test
  (:require [clojure.string :as str]
            [bakery.model.product :as product]
            [bakery.test-support :refer [check]]))

(defn- test-movements []
  (check "perda sai com sinal negativo" {:movement {:kind "loss" :quantity -3 :reason "queimou"}}
             (product/validate-movement {:kind "loss" :quantity "3" :reason " queimou "}))
  (check "ajuste aceita sinal" -2 (get-in (product/validate-movement {:kind "adjustment" :quantity "-2" :reason "inventário"}) [:movement :quantity]))
  (check "entrada não aceita negativo, zero nem sem motivo" [true true true true]
             (mapv #(contains? (product/validate-movement %) :error)
                   [{:kind "inbound" :quantity "-1" :reason "x"} {:kind "inbound" :quantity "0" :reason "x"}
                    {:kind "inbound" :quantity "5" :reason " "} {:kind "sale" :quantity "5" :reason "x"}]))
  (check "estoque baixo usa o mínimo do produto" [true false true]
             [(product/low-stock? {:stock 4 :minimum_stock 5}) (product/low-stock? {:stock 5 :minimum_stock 5})
              (product/low-stock? {:stock 9})]))

(defn- test-validation []
  (check "produto válido normaliza preço e estoque"
             {:product {:name "Pão de queijo" :category "Salgados" :price "4.50" :stock 60 :minimum_stock 10}}
             (product/validate {:name "  Pão de queijo " :category "Salgados"
                               :price "4,50" :stock "60"}))
  (check "preço inteiro é aceito" "10"
             (get-in (product/validate {:name "x" :category "Bolos" :price "10" :stock "0"})
                     [:product :price]))
  (check "campos inválidos geram um erro por campo"
             #{:name :category :price :stock}
             (into #{} (keys (:errors (product/validate {:name " " :category "Pizza"
                                                       :price "1,234" :stock "-1"})))))
  (check "formulário inválido devolve os campos para reexibir" "Pizza"
             (get-in (product/validate {:category "Pizza"}) [:fields :category]))
  (check "estoque mínimo informado e inválido" [3 true]
             [(get-in (product/validate {:name "x" :category "Bolos" :price "1" :stock "0" :minimum_stock "3"}) [:product :minimum_stock])
              (contains? (:errors (product/validate {:name "x" :category "Bolos" :price "1" :stock "0" :minimum_stock "-1"})) :minimum_stock)])
  (check "nome acima de 120 caracteres é rejeitado" true
             (contains? (:errors (product/validate {:name (str/join "" (repeat 121 "a"))
                                                  :category "Doces" :price "1" :stock "1"}))
                        :name)))

(defn- test-display []
  (check "estoque baixo abaixo de 10" [true false]
             [(product/low-stock? {:stock 9}) (product/low-stock? {:stock 10})])
  (check "produto do banco vira campos de formulário"
             {:name "Sonho" :category "Doces" :price "7,00" :stock "25" :minimum_stock "10"}
             (product/to-form {:id 3 :name "Sonho" :category "Doces"
                                       :price "7.00" :stock 25})))

(defn run-tests
  "Executa os testes de bakery.model.product."
  []
  (test-movements)
  (test-validation)
  (test-display))
