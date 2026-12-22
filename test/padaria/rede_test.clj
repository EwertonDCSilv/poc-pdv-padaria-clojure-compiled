;; padaria.rede-test — promoções, CPF/CNPJ (Caelum Stella), lojas e métricas.
(ns padaria.rede-test
  (:require [clojure.string :as str]
            [padaria.documentos :as documentos]
            [padaria.metricas :as metricas]
            [padaria.model.loja :as loja]
            [padaria.model.promocao :as promocao]
            [padaria.model.venda :as venda]
            [padaria.teste :refer [verificar]]))

(def ^:private catalogo
  {1 {:id 1 :nome "Pão francês" :categoria "Pães" :preco "0.90" :estoque 100}
   2 {:id 2 :nome "Café" :categoria "Bebidas" :preco "5.00" :estoque 10}
   3 {:id 3 :nome "Sonho" :categoria "Doces" :preco "4.00" :estoque 20}})

(def ^:private leve3-pague2
  {:nome "Leve 3 sonhos, pague 2" :tipo "leve_pague" :produto_id 3 :leve 3 :pague 2})

(def ^:private paes-fim-do-dia
  {:nome "Pão do fim do dia" :tipo "horario" :categoria "Pães" :percentual "30.00" :hora_inicio 18 :hora_fim 20})

(defn- testar-documentos []
  (verificar "CPF válido com e sem pontuação" [true true]
             [(documentos/cpf-valido? "529.982.247-25") (documentos/cpf-valido? "52998224725")])
  (verificar "CPF com verificador errado, curto ou repetido é inválido" [false false false]
             [(documentos/cpf-valido? "529.982.247-26") (documentos/cpf-valido? "5299822472")
              (documentos/cpf-valido? "111.111.111-11")])
  (verificar "CNPJ válido e inválido" [true false]
             [(documentos/cnpj-valido? "11.222.333/0001-81") (documentos/cnpj-valido? "11.222.333/0001-82")])
  (verificar "formata e mascara" ["529.982.247-25" "11.222.333/0001-81" "***.982.247-**"]
             [(documentos/formatar-cpf "52998224725") (documentos/formatar-cnpj "11222333000181")
              (documentos/mascarar-cpf "52998224725")]))

(defn- testar-validacao-promocao []
  (verificar "leve e pague válidos" {:tipo "leve_pague" :produto_id 3 :leve 3 :pague 2 :percentual nil}
             (select-keys (:promocao (promocao/validar {:nome "L3P2" :tipo "leve_pague" :produto_id "3"
                                                         :leve "3" :pague "2" :percentual "10"}))
                          [:tipo :produto_id :leve :pague :percentual]))
  (verificar "pague precisa ser menor que leve" #{:pague}
             (into #{} (keys (:erros (promocao/validar {:nome "X" :tipo "leve_pague" :produto_id "3" :leve "2" :pague "2"})))))
  (verificar "horário exige percentual e faixa válida" #{:percentual :hora_fim}
             (into #{} (keys (:erros (promocao/validar {:nome "X" :tipo "horario" :percentual "95"
                                                   :hora_inicio "18" :hora_fim "18"})))))
  (verificar "vigência com fim antes do início" #{:fim}
             (into #{} (keys (:erros (promocao/validar {:nome "X" :tipo "horario" :percentual "10" :hora_inicio "6"
                                                   :hora_fim "9" :inicio "2026-12-10" :fim "2026-12-01"})))))
  (verificar "descreve as regras" ["Leve 3, pague 2" "30% das 18h às 20h" "12,5% das 6h às 9h"]
             [(promocao/descrever leve3-pague2) (promocao/descrever paes-fim-do-dia)
              (promocao/descrever {:tipo "horario" :percentual "12.50" :hora_inicio 6 :hora_fim 9})]))

(defn- testar-vigencia []
  (verificar "horário: início inclusivo, fim exclusivo" [false true true false]
             (mapv #(promocao/vigente? paes-fim-do-dia "2026-12-10" %) [17 18 19 20]))
  (verificar "datas de vigência inclusivas" [false true true false]
             (mapv #(promocao/vigente? (assoc leve3-pague2 :inicio "2026-12-10" :fim "2026-12-11") % 9)
                   ["2026-12-09" "2026-12-10" "2026-12-11" "2026-12-12"]))
  (verificar "promoção desativada não vale" false
             (promocao/vigente? (assoc leve3-pague2 :ativa false) "2026-12-10" 9)))

(defn- testar-aplicacao []
  (let [r (venda/montar {:q_1 "10" :q_3 "7" :forma "debito"} catalogo
                        {:promocoes [leve3-pague2 paes-fim-do-dia] :dia "2026-12-10" :hora 19})
        v (:venda r)]
    (verificar "leve 3 pague 2 com 7 sonhos dá 2 de graça" ["8.00" "Leve 3 sonhos, pague 2"]
               [(get-in v [:itens 1 :desconto]) (get-in v [:itens 1 :promocao])])
    (verificar "30% nos pães às 19h" ["2.70" "Pão do fim do dia"]
               [(get-in v [:itens 0 :desconto]) (get-in v [:itens 0 :promocao])])
    (verificar "totais com promoções" {:subtotal "37.00" :desconto_promocoes "10.70" :desconto "0.00" :total "26.30"}
               (select-keys v [:subtotal :desconto_promocoes :desconto :total])))
  (let [v (:venda (venda/montar {:q_1 "10" :desconto "10%" :forma "debito"} catalogo
                                {:promocoes [paes-fim-do-dia] :dia "2026-12-10" :hora 12}))]
    (verificar "fora do horário não há promoção; desconto manual segue" ["0.00" "0.90" "8.10"]
               [(:desconto_promocoes v) (:desconto v) (:total v)]))
  (let [promo-tudo {:nome "Tudo 10%" :tipo "horario" :percentual "10" :hora_inicio 0 :hora_fim 24}
        v (:venda (venda/montar {:q_3 "3" :forma "debito"} catalogo
                                {:promocoes [promo-tudo leve3-pague2] :dia "2026-12-10" :hora 8}))]
    (verificar "item recebe só a promoção de maior desconto" ["4.00" "Leve 3 sonhos, pague 2"]
               [(get-in v [:itens 0 :desconto]) (get-in v [:itens 0 :promocao])]))
  (verificar "desconto manual incide sobre o valor já com promoção" true
             (contains? (:erros (venda/montar {:q_3 "3" :desconto "12" :forma "debito"} catalogo
                                              {:promocoes [leve3-pague2] :dia "2026-12-10" :hora 8}))
                        :desconto)))

(defn- testar-cpf-na-nota []
  (verificar "CPF na nota fica só com dígitos" "52998224725"
             (get-in (venda/montar {:q_2 "1" :forma "pix" :cpf "529.982.247-25"} catalogo) [:venda :cpf]))
  (verificar "sem CPF a venda segue" nil
             (get-in (venda/montar {:q_2 "1" :forma "pix" :cpf " "} catalogo) [:venda :cpf]))
  (verificar "CPF inválido é erro do campo" "CPF inválido: confira os 11 dígitos."
             (get-in (venda/montar {:q_2 "1" :forma "pix" :cpf "123.456.789-00"} catalogo) [:erros :cpf])))

(defn- testar-loja []
  (verificar "loja com CNPJ só com dígitos, cidade, região e fuso padrão"
             {:nome "Centro" :cnpj "11222333000181" :cidade "São Paulo" :regiao "Sem região" :endereco nil
              :fuso "America/Sao_Paulo" :abre nil :fecha nil}
             (:loja (loja/validar-loja {:nome " Centro " :cnpj "11.222.333/0001-81" :cidade ""})))
  (verificar "região, endereço, fuso e horário normalizado"
             {:regiao "Zona Sul" :endereco "Rua A, 10" :fuso "America/Manaus" :abre "06:30" :fecha "20:00"}
             (select-keys (:loja (loja/validar-loja {:nome "Sul" :regiao " Zona Sul " :endereco "Rua A, 10"
                                                     :fuso "America/Manaus" :abre "6:30" :fecha "20:00"}))
                          [:regiao :endereco :fuso :abre :fecha]))
  (verificar "fuso fora da lista e horário inválido" #{:fuso :abre}
             (into #{} (keys (:erros (loja/validar-loja {:nome "X" :fuso "Europe/Lisbon" :abre "25:00"})))))
  (verificar "fechamento antes da abertura" "O fechamento deve ser depois da abertura."
             (get-in (loja/validar-loja {:nome "X" :abre "20:00" :fecha "06:00"}) [:erros :fecha]))
  (verificar "CNPJ inválido e nome vazio" #{:nome :cnpj}
             (into #{} (keys (:erros (loja/validar-loja {:nome "" :cnpj "123"})))))
  (verificar "terminal precisa de nome" [{:nome "Caixa 2"} "Informe o nome do terminal."]
             [(:terminal (loja/validar-terminal {:nome "Caixa 2"}))
              (get-in (loja/validar-terminal {:nome "  "}) [:erros :terminal])]))

(defn- testar-metricas []
  (let [m (-> (metricas/vazio)
              (metricas/registrar "/caixa" "get" 200 3000)
              (metricas/registrar "/caixa" "get" 200 70000)
              (metricas/registrar "/login" "post" 401 1500000))
        t (metricas/texto m [["padaria_caixas_abertos" "Caixas abertos agora." 2]])]
    (verificar "contador por rota, método e status" true
               (str/includes? t "padaria_http_requisicoes_total{rota=\"/caixa\",metodo=\"get\",status=\"200\"} 2"))
    (verificar "baldes cumulativos" ["{le=\"0.005\"} 1" "{le=\"0.1\"} 2" "{le=\"2.5\"} 3" "{le=\"+Inf\"} 3"]
               (mapv #(re-find (re-pattern (str "\\{le=\"" % "\"\\} \\d+")) t) ["0\\.005" "0\\.1" "2\\.5" "\\+Inf"]))
    (verificar "soma em segundos sem ponto flutuante" true
               (str/includes? t "padaria_http_duracao_segundos_sum 1.573000"))
    (verificar "medidor com HELP e TYPE" true
               (str/includes? t "# TYPE padaria_caixas_abertos gauge\npadaria_caixas_abertos 2"))))

(defn testar []
  (testar-documentos)
  (testar-validacao-promocao)
  (testar-vigencia)
  (testar-aplicacao)
  (testar-cpf-na-nota)
  (testar-loja)
  (testar-metricas))
