;; padaria.db.migracoes — evolução versionada do esquema com Flyway.
;;
;; db/init.sql cria a versão base só na primeira subida do volume; as tabelas
;; novas ficam em db/migracoes/V<n>__<descricao>.sql e são aplicadas pelo
;; binário web (e pelo de tarefas) ao iniciar. O Flyway registra cada versão
;; em flyway_schema_history, roda cada uma numa transação e serializa binários
;; que sobem ao mesmo tempo. Migrações aplicadas nunca são editadas: o Flyway
;; recusa a subida quando o checksum muda. Crie outra versão.
;;
;; Adoção sobre o mecanismo anterior (tabela schema_migracoes, V1 a V5 em
;; Clojure): sem histórico do Flyway, o baseline é a maior versão de
;; schema_migracoes, e só as versões seguintes rodam. Um banco novo, apenas
;; com init.sql, faz baseline em 0 e aplica V1 em diante. schema_migracoes
;; fica como registro histórico.
;;
;; A configuração vai por Properties: `locations(String...)` é varargs e não
;; passa pela ponte JVM.
(ns padaria.db.migracoes
  (:require [padaria.db.postgres :as pg])
  (:import (java.util Properties)
           (org.flywaydb.core Flyway)))

(def versao-atual
  "Maior V<n> de db/migracoes. /ready compara o banco com ela, e o teste
  unitário confere que os arquivos e esta constante andam juntos."
  8)

(defn local
  "Diretório dos .sql: DB_MIGRACOES, ou db/migracoes relativo ao diretório de
  trabalho (raiz do projeto no host, /app na imagem)."
  []
  (or (System/getenv "DB_MIGRACOES") "db/migracoes"))

(defn- tabela?
  [db nome]
  (:existe (pg/consultar-um db "SELECT to_regclass(?) IS NOT NULL AS existe" [nome])))

(defn versao-legada
  "Maior versão aplicada pelo mecanismo anterior, ou 0 sem schema_migracoes."
  [db]
  (if (tabela? db "schema_migracoes")
    (or (:v (pg/consultar-um db "SELECT max(versao) AS v FROM schema_migracoes" [])) 0)
    0))

(defn versoes-aplicadas
  "Conjunto das versões que o Flyway executou com sucesso (sem o baseline)."
  [db]
  (if (tabela? db "flyway_schema_history")
    (set (map :v (pg/consultar db (str "SELECT CAST(version AS integer) AS v FROM flyway_schema_history"
                                       " WHERE success AND type = 'SQL'") [])))
    #{}))

(defn versao-banco
  "Versão atual do esquema segundo o Flyway (inclui o baseline), ou nil."
  [db]
  (when (tabela? db "flyway_schema_history")
    (:v (pg/consultar-um db (str "SELECT max(CAST(version AS integer)) AS v FROM flyway_schema_history"
                                 " WHERE success AND version IS NOT NULL") []))))

(defn- configuracao
  [db baseline]
  (doto (Properties.)
    (.setProperty "flyway.url" (:url db))
    (.setProperty "flyway.user" (:user db))
    (.setProperty "flyway.password" (:password db))
    (.setProperty "flyway.locations" (str "filesystem:" (local)))
    (.setProperty "flyway.failOnMissingLocations" "true")
    (.setProperty "flyway.baselineOnMigrate" "true")
    (.setProperty "flyway.baselineVersion" (str baseline))
    (.setProperty "flyway.baselineDescription" (if (pos? baseline)
                                                 "adocao do Flyway sobre schema_migracoes"
                                                 "esquema base de db/init.sql"))
    (.setProperty "flyway.cleanDisabled" "true")
    ;; slf4j-nop: sem linhas multilinha do java.util.logging no stdout, que
    ;; quebrariam os logs JSON. Falhas continuam como exceção.
    (.setProperty "flyway.loggers" "slf4j")))

(defn aplicar!
  "Aplica as migrações pendentes e devolve o vetor das versões aplicadas
  agora (vazio quando o esquema já está em dia)."
  [db]
  (let [antes (versoes-aplicadas db)
        flyway (.load (.configuration (Flyway/configure) (configuracao db (versao-legada db))))]
    (.migrate flyway)
    (vec (sort (remove #(contains? antes %) (versoes-aplicadas db))))))
