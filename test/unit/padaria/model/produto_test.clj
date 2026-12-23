;; padaria.model.produto-test — testes unitários de padaria.model.produto.
(ns padaria.model.produto-test
  (:require [clojure.string :as str]
            [padaria.model.produto :as produto]
            [padaria.teste :refer [verificar]]))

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

(defn- testar-validacao []
  (verificar "produto válido normaliza preço e estoque"
             {:produto {:nome "Pão de queijo" :categoria "Salgados" :preco "4.50" :estoque 60 :estoque_minimo 10}}
             (produto/validar {:nome "  Pão de queijo " :categoria "Salgados"
                               :preco "4,50" :estoque "60"}))
  (verificar "preço inteiro é aceito" "10"
             (get-in (produto/validar {:nome "x" :categoria "Bolos" :preco "10" :estoque "0"})
                     [:produto :preco]))
  (verificar "campos inválidos geram um erro por campo"
             #{:nome :categoria :preco :estoque}
             (into #{} (keys (:erros (produto/validar {:nome " " :categoria "Pizza"
                                                       :preco "1,234" :estoque "-1"})))))
  (verificar "formulário inválido devolve os campos para reexibir" "Pizza"
             (get-in (produto/validar {:categoria "Pizza"}) [:campos :categoria]))
  (verificar "estoque mínimo informado e inválido" [3 true]
             [(get-in (produto/validar {:nome "x" :categoria "Bolos" :preco "1" :estoque "0" :estoque_minimo "3"}) [:produto :estoque_minimo])
              (contains? (:erros (produto/validar {:nome "x" :categoria "Bolos" :preco "1" :estoque "0" :estoque_minimo "-1"})) :estoque_minimo)])
  (verificar "nome acima de 120 caracteres é rejeitado" true
             (contains? (:erros (produto/validar {:nome (str/join "" (repeat 121 "a"))
                                                  :categoria "Doces" :preco "1" :estoque "1"}))
                        :nome)))

(defn- testar-exibicao []
  (verificar "estoque baixo abaixo de 10" [true false]
             [(produto/estoque-baixo? {:estoque 9}) (produto/estoque-baixo? {:estoque 10})])
  (verificar "produto do banco vira campos de formulário"
             {:nome "Sonho" :categoria "Doces" :preco "7,00" :estoque "25" :estoque_minimo "10"}
             (produto/para-formulario {:id 3 :nome "Sonho" :categoria "Doces"
                                       :preco "7.00" :estoque 25})))

(defn testar
  "Executa os testes de padaria.model.produto."
  []
  (testar-movimentos)
  (testar-validacao)
  (testar-exibicao))
