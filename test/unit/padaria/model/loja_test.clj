;; padaria.model.loja-test — testes unitários de padaria.model.loja.
(ns padaria.model.loja-test
  (:require [padaria.model.loja :as loja]
            [padaria.teste :refer [verificar]]))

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

(defn testar
  "Executa os testes de padaria.model.loja."
  []
  (testar-loja))
