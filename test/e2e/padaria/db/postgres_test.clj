;; padaria.db.postgres-test — e2e de padaria.db.postgres. PostgreSQL real: versão do cache pelo snapshot MVCC.
(ns padaria.db.postgres-test
  (:require [clojure.string :as str]
            [padaria.db.postgres :as pg]
            [padaria.teste :refer [verificar]])
  (:import (java.util UUID)))

(defn- sql-valor [db tabela id]
  (:valor (pg/consultar-um db (str "SELECT valor FROM " tabela " WHERE id = ?") [id])))

(defn- testar-banco [cfg]
  (let [a (pg/criar cfg) b (pg/criar cfg)
        tabela (str "cache_teste_" (str/replace (str (UUID/randomUUID)) "-" ""))
        n (atom 0)
        ler #(pg/com-cache b [:teste tabela] 30000
                          (fn [] (swap! n inc) (sql-valor b tabela 1)))]
    (try
      (pg/executar-script! a (str "CREATE TABLE " tabela " (id int PRIMARY KEY, valor text);"
                                  " INSERT INTO " tabela " VALUES (1, 'antes'), (2, 'outro')"))
      (verificar "primeira consulta busca SQL" "antes" (ler))
      (verificar "consulta seguinte reaproveita SQL" "antes" (ler))
      (verificar "SQL executou só uma vez" 1 @n)
      (pg/executar! a (str "UPDATE " tabela " SET valor = 'depois' WHERE id = 1") [])
      (verificar "UPDATE por outra conexão invalida imediatamente" "depois" (ler))
      (try
        (pg/transacao a
                      (fn [tx]
                        (pg/transacao tx #(pg/executar! % (str "UPDATE " tabela " SET valor = 'rollback' WHERE id = 1") []))
                        (verificar "transação lê sua escrita sem cache" "rollback"
                                   (pg/com-cache tx [:teste tabela] 30000 #(sql-valor tx tabela 1)))
                        (throw (ex-info "rollback intencional" {}))))
        (catch Exception _ nil))
      (verificar "transação interna não fez commit antecipado" "depois" (sql-valor b tabela 1))
      (verificar "rollback não contamina cache" "depois" (ler))
      ;; O xid menor continua aberto enquanto o maior faz commit. Um MAX(id)
      ;; não detectaria o commit posterior do menor; o snapshot detecta.
      (pg/transacao a
                    (fn [tx]
                      (pg/executar! tx (str "UPDATE " tabela " SET valor = 'commit-tardio' WHERE id = 1") [])
                      (pg/executar! b (str "UPDATE " tabela " SET valor = 'maior' WHERE id = 2") [])
                      (verificar "escrita não confirmada permanece invisível" "depois" (ler))))
      (verificar "commits fora de ordem invalidam o cache" "commit-tardio" (ler))
      (finally
        (pg/executar-script! a (str "DROP TABLE IF EXISTS " tabela))
        (pg/fechar! a) (pg/fechar! b)))))

(defn testar
  "Executa os testes e2e de padaria.db.postgres com a configuração `cfg`."
  [cfg]
  (testar-banco cfg))
