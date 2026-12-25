;; bakery.db.postgres — adaptador PostgreSQL sobre JDBC.
;;
;; O binário é nativo; as classes java.sql e o driver org.postgresql vivem numa
;; JVM carregada sob demanda pela ponte do compilador (build --jvm-interop).
;; Objetos Java (Connection, PreparedStatement, ResultSet) chegam aqui como
;; handles opacos; números e strings são copiados na fronteira.
;;
;; O adaptador expõe só dados Clojure: linhas como mapas com chaves keyword.
;; Inteiros SQL viram longs e BOOLEAN vira true/false; os demais tipos chegam
;; como string (NUMERIC, TIMESTAMPTZ, ...), para não vazar handles
;; BigDecimal/Timestamp para cima.
;;
;; As conexões vêm de um pool HikariCP pequeno (o processo é single-thread:
;; o ganho é reconexão após restart do banco, validação e timeouts, não
;; paralelismo). Cada operação fora de transação toma uma conexão e a devolve;
;; `transaction` e `with-session` fixam uma conexão durante `f`. O pool cria
;; threads Java próprias, mas só a thread principal usa a ponte.
(ns bakery.db.postgres
  (:require [bakery.infra.cache :as cache]
            [bakery.observability.trace :as trace])
  (:import (com.zaxxer.hikari HikariConfig HikariDataSource)
           (java.sql SQLException)))

(def ^:private integer-types
  "Códigos java.sql.Types lidos com getLong: SMALLINT, INTEGER e BIGINT."
  #{5 4 -5})

(def ^:private boolean-types
  "Códigos java.sql.Types lidos com getBoolean: BOOLEAN e BIT (o pgjdbc
  descreve boolean como BIT)."
  #{16 -7})

(defn create
  "Cria o descritor do banco a partir de `config` (:db-url :db-user
  :db-password :db-pool-max :db-pool-timeout-ms :db-pool-name). Não abre
  conexão: o pool nasce na primeira consulta."
  [config]
  {:url (:db-url config)
   :user (:db-user config)
   :password (:db-password config)
   :pool-max (or (:db-pool-max config) 3)
   :pool-timeout-ms (or (:db-pool-timeout-ms config) 2000)
   :pool-name (or (:db-pool-name config) "bakery")
   :cache (cache/create config)
   :pool (atom nil)})

(defn- new-pool
  "HikariDataSource configurado por setters (sem varargs nem callbacks).
  `initializationFailTimeout` -1: o processo sobe mesmo com o banco fora, e
  cada `getConnection` espera no máximo `pool-timeout-ms`."
  [db]
  (let [wait (:pool-timeout-ms db)
        cfg (doto (HikariConfig.)
              (.setJdbcUrl (:url db))
              (.setUsername (:user db))
              (.setPassword (:password db))
              (.setPoolName (:pool-name db))
              (.setMaximumPoolSize (:pool-max db))
              (.setMinimumIdle 1)
              (.setConnectionTimeout wait)
              (.setValidationTimeout (max 250 (quot wait 2)))
              (.setInitializationFailTimeout -1))]
    (HikariDataSource. cfg)))

(defn- pool!
  [db]
  (or @(:pool db) (reset! (:pool db) (new-pool db))))

(defn- with-connection
  "(f conexão): a da transação ou sessão fixa, ou uma emprestada do pool e
  devolvida ao terminar."
  [db f]
  (if-let [fixed (or (:tx-connection db) (:connection-session db))]
    (f fixed)
    (with-open [conn (.getConnection (pool! db))]
      (f conn))))

(defn with-session
  "Executa (f db) com uma única conexão fixa, sem abrir transação. Para estado
  de sessão do PostgreSQL, como `pg_advisory_lock`, que precisa ser liberado
  na mesma conexão."
  [db f]
  (if (or (:tx-connection db) (:connection-session db))
    (f db)
    (with-open [conn (.getConnection (pool! db))]
      (f (assoc db :connection-session conn)))))

(defn close!
  "Fecha o pool, se existir. Idempotente."
  [db]
  (cache/close! (:cache db))
  (when-let [pool @(:pool db)]
    (reset! (:pool db) nil)
    (.close pool)))

(defn- prepare
  "PreparedStatement de `sql` com `params` ligados por posição (setObject)."
  [conn sql params]
  (let [ps (.prepareStatement conn sql)]
    (loop [i 1
           remaining (seq params)]
      (when remaining
        (.setObject ps i (first remaining))
        (recur (inc i) (next remaining))))
    ps))

(defn- columns
  "Vetor de [keyword tipo-sql] das colunas do ResultSet `rs`."
  [rs]
  (let [md (.getMetaData rs)
        n (.getColumnCount md)]
    (loop [i 1
           acc []]
      (if (> i n)
        acc
        (recur (inc i)
               (conj acc [(keyword (.getColumnLabel md i)) (.getColumnType md i)]))))))

(defn- parse-value
  "Valor da coluna `i` da linha atual de `rs`; nil para SQL NULL."
  [rs i kind]
  (cond
    (contains? integer-types kind) (let [v (.getLong rs i)]
                                      (if (.wasNull rs) nil v))
    (contains? boolean-types kind) (let [v (.getBoolean rs i)]
                                       (if (.wasNull rs) nil v))
    :else (.getString rs i)))

(defn- parse-line
  "Mapa coluna->valor da linha atual de `rs`."
  [rs cols]
  (loop [i 1
         remaining cols
         line {}]
    (if (empty? remaining)
      line
      (let [[k kind] (first remaining)]
        (recur (inc i) (rest remaining) (assoc line k (parse-value rs i kind)))))))

(defn- parse-lines
  "Consome `rs` inteiro em um vetor de mapas (eager)."
  [rs]
  (let [cols (columns rs)]
    (loop [acc []]
      (if (.next rs)
        (recur (conj acc (parse-line rs cols)))
        acc))))

(defn query
  "Executa a consulta `sql` com `params` e devolve um vetor de mapas.
  Exceções SQL propagam como exceções Java capturáveis."
  ([db sql] (query db sql []))
  ([db sql params]
   (trace/sql "query"
     #(with-connection db
        (fn [conn]
          (with-open [ps (prepare conn sql params)
                      rs (.executeQuery ps)]
            (parse-lines rs)))))))

(defn query-one
  "Primeira linha de `query`, ou nil."
  [db sql params]
  (first (query db sql params)))

(defn cache-version
  "Snapshot MVCC: muda quando escritas começam/terminam, inclusive em outro
  processo. Não usa MAX(id), que perderia commits fora de ordem. O início
  do servidor separa reinícios/restaurações do PostgreSQL."
  [db]
  (query-one db (str "SELECT pg_current_snapshot()::text AS snapshot,"
                        " pg_postmaster_start_time()::text AS start, current_database() AS database") []))

(defn with-cache
  "Cache ao lado da consulta. Transações sempre leem o banco; chaves incluem
  identidade do banco e snapshot. Escritas (web, worker, tarefas ou SQL)
  tornam as versões anteriores inacessíveis após o commit."
  ([db key ttl f] (with-cache db key ttl f (fn [_] true)))
  ([db key ttl f keep?]
   (with-cache db key ttl f keep? nil))
  ([db key ttl f keep? codec]
   (if (or (:tx-connection db) (not (cache/active? (:cache db))))
     (f)
     (cache/fetch! (:cache db) [(:url db) (:user db) key]
                    (cache-version db) ttl f keep? codec))))

(defn run!
  "Executa o comando `sql` (INSERT/UPDATE/DELETE) e devolve as linhas afetadas."
  [db sql params]
  (trace/sql "update"
    #(with-connection db
       (fn [conn]
         (with-open [ps (prepare conn sql params)]
           (.executeUpdate ps))))))

(defn run-script!
  "Executa `sql` com várias instruções separadas por ';' (DDL de migração).
  Usa Statement simples: PreparedStatement não aceita múltiplos comandos."
  [db sql]
  (with-connection db
    (fn [conn]
      (let [st (.createStatement conn)]
        (try
          (.execute st sql)
          (finally (.close st)))))))

(defn transaction
  "Executa (f db) numa transação JDBC: commit no sucesso, rollback e
  relançamento em qualquer exceção. Chamadas internas participam da transação
  externa (sem commit próprio). A conexão fica fixa: uma falha nunca reconecta
  no meio da operação; ao terminar, volta ao pool. O descritor é usado por um
  processo single-thread."
  [db f]
  (if (:tx-connection db)
    (f db)
    (let [run (fn [conn]
                (.setAutoCommit conn false)
                (try
                  (let [result (f (assoc db :tx-connection conn))]
                    (.commit conn)
                    result)
                  (catch Throwable e
                    (.rollback conn)
                    (throw e))
                  (finally
                    (.setAutoCommit conn true))))]
      (if-let [session (:connection-session db)]
        (run session)
        (with-open [conn (.getConnection (pool! db))]
          (run conn))))))

(defn uniqueness-violation?
  "Verdadeiro se `e` é uma SQLException de chave única (SQLSTATE 23505)."
  [e]
  (and (instance? SQLException e) (= "23505" (.getSQLState e))))

(defn healthy?
  "Verdadeiro quando o banco responde a SELECT 1."
  [db]
  (try
    (= 1 (:ok (query-one db "SELECT 1 AS ok" [])))
    (catch Exception _ false)))
