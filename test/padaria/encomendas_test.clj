;; padaria.encomendas-test — validação, estados, agenda e avisos das encomendas.
(ns padaria.encomendas-test
  (:require [clojure.string :as str]
            [padaria.formato :as formato]
            [padaria.model.encomenda :as encomenda]
            [padaria.teste :refer [verificar]]))

(def ^:private agora "2026-12-09T15:00")

(def ^:private valida
  {:cliente " Maria " :telefone "(11) 99999-0000" :email "Maria@Exemplo.com" :descricao "Bolo 2 kg"
   :valor "150,00" :sinal "50" :data "2026-12-10" :hora "14:30"})

(defn- testar-validacao []
  (verificar "encomenda válida normalizada"
             {:cliente "Maria" :telefone "(11) 99999-0000" :email "maria@exemplo.com" :descricao "Bolo 2 kg"
              :valor "150.00" :sinal "50.00" :retirada "2026-12-10T14:30" :observacao nil}
             (:encomenda (encomenda/validar valida agora)))
  (verificar "sinal e e-mail são opcionais" ["0.00" nil]
             ((juxt :sinal :email) (:encomenda (encomenda/validar (assoc valida :sinal "" :email "") agora))))
  (verificar "retirada no passado" "A retirada precisa ser no futuro."
             (get-in (encomenda/validar (assoc valida :data "2026-12-09" :hora "14:59") agora) [:erros :data]))
  (verificar "data inexistente" "Informe a data de retirada."
             (get-in (encomenda/validar (assoc valida :data "2026-02-30") agora) [:erros :data]))
  (verificar "sinal acima do valor" "O sinal não pode passar do valor."
             (get-in (encomenda/validar (assoc valida :sinal "200") agora) [:erros :sinal]))
  (verificar "campos obrigatórios" #{:cliente :telefone :descricao :valor :data}
             (into #{} (keys (:erros (encomenda/validar {} agora)))))
  (verificar "formulário inválido devolve os campos" "Bolo 2 kg"
             (get-in (encomenda/validar (assoc valida :valor "x") agora) [:campos :descricao])))

(defn- testar-estados []
  (verificar "transições permitidas" ["EM_PRODUCAO" "PRONTA" "ENTREGUE" "CANCELADA"]
             [(encomenda/transicao "AGENDADA" "produzir") (encomenda/transicao "EM_PRODUCAO" "pronta")
              (encomenda/transicao "PRONTA" "entregar") (encomenda/transicao "PRONTA" "cancelar")])
  (verificar "entregue não volta" [nil nil] [(encomenda/transicao "ENTREGUE" "cancelar") (encomenda/transicao "AGENDADA" "entregar")])
  (verificar "ações por status" [["produzir" "pronta" "cancelar"] []]
             [(encomenda/acoes-possiveis "AGENDADA") (encomenda/acoes-possiveis "CANCELADA")])
  (verificar "todo status tem rótulo" ["Em produção" true]
             [(get encomenda/rotulos-status "EM_PRODUCAO")
              (every? #(string? (get encomenda/rotulos-status %)) encomenda/status-validos)]))

(defn- testar-agenda []
  (let [xs [{:id 1 :dia "2026-12-11" :retirada_local "2026-12-11T09:00" :valor "10.00"}
            {:id 2 :dia "2026-12-10" :retirada_local "2026-12-10T16:00" :valor "20.00"}
            {:id 3 :dia "2026-12-10" :retirada_local "2026-12-10T08:00" :valor "5.50"}]
        ag (encomenda/agenda xs #(formato/rotulo-dia "2026-12-10" %))]
    (verificar "dias em ordem cronológica" ["2026-12-10" "2026-12-11"] (mapv :dia ag))
    (verificar "encomendas do dia por hora" [3 2] (mapv :id (:encomendas (first ag))))
    (verificar "rótulos e total do dia" ["Hoje" "Amanhã" "25.50"] [(:rotulo (first ag)) (:rotulo (second ag)) (:total (first ag))])))

(defn- testar-avisos []
  (let [e (encomenda/textos {:id 7 :cliente "Maria" :descricao "Bolo" :retirada_local "2026-12-10T14:30"
                             :valor "150.00" :sinal "50.00" :saldo "100.00"})]
    (verificar "textos para exibição" ["10/12/2026 14:30" true] [(:retirada_texto e) (str/includes? (:saldo_texto e) "100,00")])
    (verificar "multimétodo escolhe o aviso pelo status"
               ["Encomenda #7 confirmada" "Sua encomenda #7 está pronta" "Encomenda #7 cancelada" nil nil]
               (mapv #(:assunto (encomenda/aviso-cliente % e)) ["AGENDADA" "PRONTA" "CANCELADA" "EM_PRODUCAO" "ENTREGUE"]))
    (verificar "aviso de pronta informa o saldo" true
               (str/includes? (:corpo (encomenda/aviso-cliente "PRONTA" e)) "100,00"))
    (verificar "lembrete da véspera" true (str/includes? (:corpo (encomenda/lembrete e)) "10/12/2026 14:30"))))

(defn- testar-datas []
  (verificar "soma de dias atravessa ano" ["2027-01-01" "2026-02-28"]
             [(formato/somar-dias "2026-12-31" 1) (formato/somar-dias "2026-03-01" -1)])
  (verificar "rótulos relativos" ["Hoje" "Amanhã" "Ontem" "sexta-feira, 11/12"]
             (mapv #(formato/rotulo-dia "2026-12-09" %) ["2026-12-09" "2026-12-10" "2026-12-08" "2026-12-11"]))
  (verificar "data local para exibição" "10/12/2026 14:30" (formato/data-hora-local "2026-12-10T14:30"))
  (verificar "data válida" [true false false] (mapv encomenda/data-valida? ["2024-02-29" "2026-02-29" "10/12/2026"])))

(defn testar
  "Executa os casos das encomendas."
  []
  (testar-validacao)
  (testar-estados)
  (testar-agenda)
  (testar-avisos)
  (testar-datas))
