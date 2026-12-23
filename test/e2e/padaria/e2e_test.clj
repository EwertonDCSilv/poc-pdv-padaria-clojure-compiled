;; padaria.e2e-test — executa os testes e2e contra PostgreSQL e Redis reais.
;; Cada test/e2e/padaria/<caminho>_test.clj testa o namespace de mesmo caminho
;; em src/. Roda como binário nativo, sem callbacks Java. Cada execução usa
;; chaves, tabelas e terminais próprios e limpa o que criou. O fluxo HTTP de
;; ponta a ponta (web, worker, tarefas e Kafka) fica em scripts/smoke.sh.
;;
;; Sem argumentos roda todas as suítes; com nomes (ex.: `e2e-test
;; repository.produtos`), só as pedidas. As suítes que não usam o Redis
;; rodam sem ele.
(ns padaria.e2e-test
  (:require [padaria.infra.cache-test :as cache-test]
            [padaria.infra.config :as config]
            [padaria.db.migracoes :as migracoes]
            [padaria.db.postgres :as pg]
            [padaria.db.postgres-test :as db-postgres-test]
            [padaria.http.cache-test :as http-cache-test]
            [padaria.repository.caixa-test :as repository-caixa-test]
            [padaria.repository.produtos-test :as repository-produtos-test]
            [padaria.teste :refer [concluir]])
  (:import (java.util UUID)))

(def ^:private suites
  "[nome testar precisa-do-esquema?]. A seleção da venda usa tabelas TEMP e
  roda até num banco sem as migrações aplicadas por este binário."
  [["cache" cache-test/testar false]
   ["http.cache" http-cache-test/testar false]
   ["db.postgres" db-postgres-test/testar true]
   ["repository.caixa" repository-caixa-test/testar true]
   ["repository.produtos" repository-produtos-test/testar false]])

(let [pedidas (set *command-line-args*)
      escolhidas (filterv #(or (empty? pedidas) (contains? pedidas (first %))) suites)
      cfg (assoc (config/carregar) :cache-ativo true
                 :cache-prefixo (str "padaria:teste:" (UUID/randomUUID)))
      db (pg/criar cfg)]
  (when (empty? escolhidas)
    (throw (ex-info (str "suíte e2e desconhecida; use: " (mapv first suites)) {:pedidas pedidas})))
  (try (when (some #(nth % 2) escolhidas) (migracoes/aplicar! db))
       (finally (pg/fechar! db)))
  (doseq [[_ testar] escolhidas]
    (testar cfg))
  (when (pos? (concluir)) (throw (ex-info "testes e2e falharam" {}))))
