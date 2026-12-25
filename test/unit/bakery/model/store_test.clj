;; bakery.model.store-test — testes unitários de bakery.model.store.
(ns bakery.model.store-test
  (:require [bakery.model.store :as store]
            [bakery.test-support :refer [check]]))

(defn- test-store []
  (check "loja com CNPJ só com dígitos, cidade, região e fuso padrão"
             {:name "Centro" :cnpj "11222333000181" :city "São Paulo" :region "Sem região" :address nil
              :timezone "America/Sao_Paulo" :opens nil :closes nil}
             (:store (store/validate-store {:name " Centro " :cnpj "11.222.333/0001-81" :city ""})))
  (check "região, endereço, fuso e horário normalizado"
             {:region "Zona Sul" :address "Rua A, 10" :timezone "America/Manaus" :opens "06:30" :closes "20:00"}
             (select-keys (:store (store/validate-store {:name "Sul" :region " Zona Sul " :address "Rua A, 10"
                                                     :timezone "America/Manaus" :opens "6:30" :closes "20:00"}))
                          [:region :address :timezone :opens :closes]))
  (check "fuso fora da lista e horário inválido" #{:timezone :opens}
             (into #{} (keys (:errors (store/validate-store {:name "X" :timezone "Europe/Lisbon" :opens "25:00"})))))
  (check "fechamento antes da abertura" "O fechamento deve ser depois da abertura."
             (get-in (store/validate-store {:name "X" :opens "20:00" :closes "06:00"}) [:errors :closes]))
  (check "CNPJ inválido e nome vazio" #{:name :cnpj}
             (into #{} (keys (:errors (store/validate-store {:name "" :cnpj "123"})))))
  (check "terminal precisa de nome" [{:name "Caixa 2"} "Informe o nome do terminal."]
             [(:terminal (store/validate-terminal {:name "Caixa 2"}))
              (get-in (store/validate-terminal {:name "  "}) [:errors :terminal])]))

(defn run-tests
  "Executa os testes de bakery.model.store."
  []
  (test-store))
