;; padaria.model.venda-test — testes unitários de padaria.model.venda.
(ns padaria.model.venda-test
  (:require [clojure.string :as str]
            [padaria.model.venda :as venda]
            [padaria.teste :refer [verificar]]))

(def ^:private catalogo
  {1 {:id 1 :nome "Pão francês" :preco "0.90" :estoque 100}
   2 {:id 2 :nome "Café" :preco "5.00" :estoque 10}})

(def ^:private catalogo-rede
  {1 {:id 1 :nome "Pão francês" :categoria "Pães" :preco "0.90" :estoque 100}
   2 {:id 2 :nome "Café" :categoria "Bebidas" :preco "5.00" :estoque 10}
   3 {:id 3 :nome "Sonho" :categoria "Doces" :preco "4.00" :estoque 20}})

(def ^:private leve3-pague2
  {:nome "Leve 3 sonhos, pague 2" :tipo "leve_pague" :produto_id 3 :leve 3 :pague 2})

(def ^:private paes-fim-do-dia
  {:nome "Pão do fim do dia" :tipo "horario" :categoria "Pães" :percentual "30.00" :hora_inicio 18 :hora_fim 20})

(defn- testar-itens []
  (verificar "quantidades dos campos q_<id>" {1 10 2 2}
             (venda/quantidades {:q_1 "10" :q_2 " 2 " :q_3 "0" :q_4 "x" :forma "pix" :q_ "1"}))
  (verificar "desconto em valor e percentual" [{:valor "2.00"} {:valor "1.80"} {:valor "0.00"}]
             [(venda/desconto "2,00" "18.00") (venda/desconto "10%" "18.00") (venda/desconto "" "18.00")])
  (verificar "desconto maior que o subtotal é erro" true
             (contains? (venda/desconto "20" "18.00") :erro)))

(defn- testar-liquidacao []
  (let [r (venda/montar {:q_1 "10" :q_2 "2" :desconto "10%" :forma "dinheiro" :recebido "50"} catalogo)]
    (verificar "dinheiro calcula total e troco"
               {:subtotal "19.00" :desconto "1.90" :total "17.10" :status "PAGA" :recebido "50.00" :troco "32.90"}
               (select-keys (:venda r) [:subtotal :desconto :total :status :recebido :troco]))
    (verificar "preço vem do catálogo, não do formulário" "0.90" (get-in r [:venda :itens 0 :preco_unitario])))
  (verificar "dinheiro sem valor recebido assume o exato" "0.00"
             (get-in (venda/montar {:q_2 "1" :forma "dinheiro" :recebido ""} catalogo) [:venda :troco]))
  (verificar "PIX fica pendente" "PENDENTE" (get-in (venda/montar {:q_2 "1" :forma "pix"} catalogo) [:venda :status]))
  (verificar "cartão entra como pago" ["PAGA" "PAGA"]
             [(get-in (venda/montar {:q_2 "1" :forma "debito"} catalogo) [:venda :status])
              (get-in (venda/montar {:q_2 "1" :forma "credito"} catalogo) [:venda :status])])
  (verificar "recebido menor que o total" {:recebido "O valor recebido é menor que o total."}
             (:erros (venda/montar {:q_2 "1" :forma "dinheiro" :recebido "4"} catalogo)))
  (verificar "sem itens e sem forma" #{:itens :forma}
             (into #{} (keys (:erros (venda/montar {:forma "cheque"} catalogo)))))
  (verificar "produto fora do catálogo" true
             (str/includes? (get-in (venda/montar {:q_99 "1" :forma "pix"} catalogo) [:erros :itens]) "catálogo")))

(defn- testar-fechamento []
  (let [f (venda/fechamento {:fundo "100" :totais [{:forma "dinheiro" :n 2 :total "30.00"} {:forma "pix" :n 1 :total "7.00"}]
                             :movimentos [{:tipo "sangria" :valor "20.00"} {:tipo "suprimento" :valor "5.00"}]
                             :contado "112.50"})]
    (verificar "esperado = fundo + dinheiro + suprimentos - sangrias" "115.00" (:esperado_dinheiro f))
    (verificar "diferença negativa é falta" "-2.50" (:diferenca f))
    (verificar "total vendido soma todas as formas" "37.00" (:total_vendas f))
    (verificar "todas as formas aparecem, com zero" [["dinheiro" 2] ["debito" 0] ["credito" 0] ["pix" 1]]
               (mapv (juxt :forma :n) (:formas f))))
  (verificar "sem contagem não há diferença" false
             (contains? (venda/fechamento {:fundo "0" :totais [] :movimentos []}) :diferenca)))

(defn- testar-aplicacao []
  (let [r (venda/montar {:q_1 "10" :q_3 "7" :forma "debito"} catalogo-rede
                        {:promocoes [leve3-pague2 paes-fim-do-dia] :dia "2026-12-10" :hora 19})
        v (:venda r)]
    (verificar "leve 3 pague 2 com 7 sonhos dá 2 de graça" ["8.00" "Leve 3 sonhos, pague 2"]
               [(get-in v [:itens 1 :desconto]) (get-in v [:itens 1 :promocao])])
    (verificar "30% nos pães às 19h" ["2.70" "Pão do fim do dia"]
               [(get-in v [:itens 0 :desconto]) (get-in v [:itens 0 :promocao])])
    (verificar "totais com promoções" {:subtotal "37.00" :desconto_promocoes "10.70" :desconto "0.00" :total "26.30"}
               (select-keys v [:subtotal :desconto_promocoes :desconto :total])))
  (let [v (:venda (venda/montar {:q_1 "10" :desconto "10%" :forma "debito"} catalogo-rede
                                {:promocoes [paes-fim-do-dia] :dia "2026-12-10" :hora 12}))]
    (verificar "fora do horário não há promoção; desconto manual segue" ["0.00" "0.90" "8.10"]
               [(:desconto_promocoes v) (:desconto v) (:total v)]))
  (let [promo-tudo {:nome "Tudo 10%" :tipo "horario" :percentual "10" :hora_inicio 0 :hora_fim 24}
        v (:venda (venda/montar {:q_3 "3" :forma "debito"} catalogo-rede
                                {:promocoes [promo-tudo leve3-pague2] :dia "2026-12-10" :hora 8}))]
    (verificar "item recebe só a promoção de maior desconto" ["4.00" "Leve 3 sonhos, pague 2"]
               [(get-in v [:itens 0 :desconto]) (get-in v [:itens 0 :promocao])]))
  (verificar "desconto manual incide sobre o valor já com promoção" true
             (contains? (:erros (venda/montar {:q_3 "3" :desconto "12" :forma "debito"} catalogo-rede
                                              {:promocoes [leve3-pague2] :dia "2026-12-10" :hora 8}))
                        :desconto)))

(defn- testar-cpf-na-nota []
  (verificar "CPF na nota fica só com dígitos" "52998224725"
             (get-in (venda/montar {:q_2 "1" :forma "pix" :cpf "529.982.247-25"} catalogo-rede) [:venda :cpf]))
  (verificar "sem CPF a venda segue" nil
             (get-in (venda/montar {:q_2 "1" :forma "pix" :cpf " "} catalogo-rede) [:venda :cpf]))
  (verificar "CPF inválido é erro do campo" "CPF inválido: confira os 11 dígitos."
             (get-in (venda/montar {:q_2 "1" :forma "pix" :cpf "123.456.789-00"} catalogo-rede) [:erros :cpf])))

(defn testar
  "Executa os testes de padaria.model.venda."
  []
  (testar-itens)
  (testar-liquidacao)
  (testar-fechamento)
  (testar-aplicacao)
  (testar-cpf-na-nota))
