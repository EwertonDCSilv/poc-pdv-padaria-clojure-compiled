;; bakery.util.documents-test — testes unitários de bakery.documents.
(ns bakery.util.documents-test
  (:require [bakery.util.documents :as documents]
            [bakery.test-support :refer [check]]))

(defn- test-documents []
  (check "CPF válido com e sem pontuação" [true true]
             [(documents/valid-cpf? "529.982.247-25") (documents/valid-cpf? "52998224725")])
  (check "CPF com verificador errado, curto ou repetido é inválido" [false false false]
             [(documents/valid-cpf? "529.982.247-26") (documents/valid-cpf? "5299822472")
              (documents/valid-cpf? "111.111.111-11")])
  (check "CNPJ válido e inválido" [true false]
             [(documents/valid-cnpj? "11.222.333/0001-81") (documents/valid-cnpj? "11.222.333/0001-82")])
  (check "formata e mascara" ["529.982.247-25" "11.222.333/0001-81" "***.982.247-**"]
             [(documents/format-cpf "52998224725") (documents/format-cnpj "11222333000181")
              (documents/mask-cpf "52998224725")]))

(defn run-tests
  "Executa os testes de bakery.documents."
  []
  (test-documents))
