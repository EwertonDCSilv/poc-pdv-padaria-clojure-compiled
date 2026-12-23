;; padaria.util.documentos-test — testes unitários de padaria.documentos.
(ns padaria.util.documentos-test
  (:require [padaria.util.documentos :as documentos]
            [padaria.teste :refer [verificar]]))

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

(defn testar
  "Executa os testes de padaria.documentos."
  []
  (testar-documentos))
