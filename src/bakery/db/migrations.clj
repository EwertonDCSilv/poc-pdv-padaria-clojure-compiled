;; bakery.db.migrations — evolução versionada do esquema com Flyway.
;;
;; db/init.sql cria a versão base só na primeira subida do volume; as tabelas
;; novas ficam em db/migrations/V<n>__<descricao>.sql e são aplicadas pelo
;; binário web (e pelo de tarefas) ao iniciar. O Flyway registra cada versão
;; em flyway_schema_history, roda cada uma numa transação e serializa binários
;; que sobem ao mesmo tempo. Migrações aplicadas nunca são editadas: o Flyway
;; recusa a subida quando o checksum muda. Crie outra versão.
;;
;; Adoção sobre o mecanismo anterior (tabela schema_migracoes, V1 a V5 em
;; Clojure): sem histórico do Flyway, o baseline é a maior versão de
;; schema_migracoes, e só as versões seguintes rodam. Um banco novo, apenas
;; com init.sql, faz baseline em 0 e aplica V1 em diante. A tabela fica como
;; registro histórico; a V9 a renomeia para schema_migrations.
;;
;; Os arquivos V1 a V8 trocaram de nome na tradução do código para inglês, com
;; o conteúdo intacto (o checksum continua o mesmo). O Flyway também compara a
;; descrição, que vem do nome do arquivo, então `apply!` atualiza as
;; descrições antigas em flyway_schema_history antes de migrar.
;;
;; A configuração vai por Properties (chaves `flyway.*`), que reúne as opções
;; num lugar só. O varargs `locations(String...)` também funcionaria com
;; `into-array` (verificado em 82c07e0).
(ns bakery.db.migrations
  (:require [bakery.db.postgres :as pg])
  (:import (java.util Properties)
           (org.flywaydb.core Flyway)))

(def current-version
  "Maior V<n> de db/migrations. /ready compara o banco com ela, e o teste
  unitário confere que os arquivos e esta constante andam juntos."
  9)

(def ^:private renamed-descriptions
  "Descrição antiga (nome do arquivo em português) -> atual, por versão."
  {"1" ["livro de estoque" "stock ledger"]
   "2" ["caixa vendas de balcao e pix" "register counter sales and pix"]
   "3" ["encomendas" "preorders"]
   "4" ["outbox transacional auditoria e tarefas diarias" "transactional outbox audit and daily jobs"]
   "5" ["lojas terminais promocoes cpf na nota e limite de login" "stores terminals promotions receipt cpf and login limit"]
   "6" ["traceparent na outbox" "outbox traceparent"]
   "7" ["ip nas falhas de login" "ip on login failures"]
   "8" ["rede regioes e estoque por loja" "network regions and store stock"]})

(defn local
  "Diretório dos .sql: DB_MIGRATIONS, ou db/migrations relativo ao diretório de
  trabalho (raiz do projeto no host, /app na imagem)."
  []
  (or (System/getenv "DB_MIGRATIONS") "db/migrations"))

(defn- table?
  [db name]
  (:exists (pg/query-one db "SELECT to_regclass(?) IS NOT NULL AS exists" [name])))

(defn legacy-version
  "Maior versão aplicada pelo mecanismo anterior, ou 0 sem a tabela dele
  (schema_migracoes, ou schema_migrations depois da V9)."
  [db]
  (cond
    (table? db "schema_migracoes")
    (or (:v (pg/query-one db "SELECT max(versao) AS v FROM schema_migracoes" [])) 0)
    (table? db "schema_migrations")
    (or (:v (pg/query-one db "SELECT max(version) AS v FROM schema_migrations" [])) 0)
    :else 0))

(defn- rename-descriptions!
  "Troca, em flyway_schema_history, as descrições antigas de V1 a V8 pelas
  dos arquivos atuais. Só mexe em linhas com a descrição antiga exata."
  [db]
  (when (table? db "flyway_schema_history")
    (doseq [[version [old new]] renamed-descriptions]
      (pg/run! db "UPDATE flyway_schema_history SET description = ? WHERE version = ? AND description = ?"
               [new version old]))))

(defn applied-versions
  "Conjunto das versões que o Flyway executou com sucesso (sem o baseline)."
  [db]
  (if (table? db "flyway_schema_history")
    (set (map :v (pg/query db (str "SELECT CAST(version AS integer) AS v FROM flyway_schema_history"
                                       " WHERE success AND type = 'SQL'") [])))
    #{}))

(defn db-version
  "Versão atual do esquema segundo o Flyway (inclui o baseline), ou nil."
  [db]
  (when (table? db "flyway_schema_history")
    (:v (pg/query-one db (str "SELECT max(CAST(version AS integer)) AS v FROM flyway_schema_history"
                                 " WHERE success AND version IS NOT NULL") []))))

(defn- configuration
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

(defn apply!
  "Aplica as migrações pendentes e devolve o vetor das versões aplicadas
  agora (vazio quando o esquema já está em dia)."
  [db]
  (rename-descriptions! db)
  (let [before (applied-versions db)
        flyway (.load (.configuration (Flyway/configure) (configuration db (legacy-version db))))]
    (.migrate flyway)
    (vec (sort (remove #(contains? before %) (applied-versions db))))))
