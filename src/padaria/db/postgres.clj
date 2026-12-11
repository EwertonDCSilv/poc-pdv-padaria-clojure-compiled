;; padaria.db.postgres — adaptador PostgreSQL sobre JDBC.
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
(ns padaria.db.postgres
  (:require [padaria.cache :as cache])
  (:import (java.sql DriverManager SQLException)))

(def ^:private tipos-inteiros
  "Códigos java.sql.Types lidos com getLong: SMALLINT, INTEGER e BIGINT."
  #{5 4 -5})

(def ^:private tipos-booleanos
  "Códigos java.sql.Types lidos com getBoolean: BOOLEAN e BIT (o pgjdbc
  descreve boolean como BIT)."
  #{16 -7})

(defn criar
  "Cria o descritor do banco a partir de `config` (:db-url :db-user
  :db-password). Não abre conexão: a primeira consulta conecta."
  [config]
  {:url (:db-url config)
   :user (:db-user config)
   :password (:db-password config)
   :cache (cache/criar config)
   :conexao (atom nil)})

(defn- conectar!
  "Abre uma conexão JDBC nova e a guarda no descritor."
  [db]
  (let [conn (DriverManager/getConnection (:url db) (:user db) (:password db))]
    (reset! (:conexao db) conn)
    conn))

(defn- conexao!
  "Conexão viva do descritor, reabrindo se a anterior caiu ou não existe."
  [db]
  (let [conn @(:conexao db)]
    (if (and conn (.isValid conn 2))
      conn
      (conectar! db))))

(defn fechar!
  "Fecha a conexão aberta, se houver. Idempotente."
  [db]
  (cache/fechar! (:cache db))
  (when-let [conn @(:conexao db)]
    (reset! (:conexao db) nil)
    (.close conn)))

(defn- preparar
  "PreparedStatement de `sql` com `params` ligados por posição (setObject)."
  [conn sql params]
  (let [ps (.prepareStatement conn sql)]
    (loop [i 1
           restantes (seq params)]
      (when restantes
        (.setObject ps i (first restantes))
        (recur (inc i) (next restantes))))
    ps))

(defn- colunas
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

(defn- ler-valor
  "Valor da coluna `i` da linha atual de `rs`; nil para SQL NULL."
  [rs i tipo]
  (cond
    (contains? tipos-inteiros tipo) (let [v (.getLong rs i)]
                                      (if (.wasNull rs) nil v))
    (contains? tipos-booleanos tipo) (let [v (.getBoolean rs i)]
                                       (if (.wasNull rs) nil v))
    :else (.getString rs i)))

(defn- ler-linha
  "Mapa coluna->valor da linha atual de `rs`."
  [rs cols]
  (loop [i 1
         restantes cols
         linha {}]
    (if (empty? restantes)
      linha
      (let [[k tipo] (first restantes)]
        (recur (inc i) (rest restantes) (assoc linha k (ler-valor rs i tipo)))))))

(defn- ler-linhas
  "Consome `rs` inteiro em um vetor de mapas (eager)."
  [rs]
  (let [cols (colunas rs)]
    (loop [acc []]
      (if (.next rs)
        (recur (conj acc (ler-linha rs cols)))
        acc))))

(defn consultar
  "Executa a consulta `sql` com `params` e devolve um vetor de mapas.
  Exceções SQL propagam como exceções Java capturáveis."
  ([db sql] (consultar db sql []))
  ([db sql params]
   (let [ps (preparar (or (:tx-conexao db) (conexao! db)) sql params)]
     (try
       (let [rs (.executeQuery ps)]
         (try
           (ler-linhas rs)
           (finally (.close rs))))
       (finally (.close ps))))))

(defn consultar-um
  "Primeira linha de `consultar`, ou nil."
  [db sql params]
  (first (consultar db sql params)))

(defn versao-cache
  "Snapshot MVCC: muda quando escritas começam/terminam, inclusive em outro
  processo. Não usa MAX(id), que perderia commits fora de ordem. O início
  do servidor separa reinícios/restaurações do PostgreSQL."
  [db]
  (consultar-um db (str "SELECT pg_current_snapshot()::text AS snapshot,"
                        " pg_postmaster_start_time()::text AS inicio, current_database() AS banco") []))

(defn com-cache
  "Cache ao lado da consulta. Transações sempre leem o banco; chaves incluem
  identidade do banco e snapshot. Escritas (web, worker, tarefas ou SQL)
  tornam as versões anteriores inacessíveis após o commit."
  ([db chave ttl f] (com-cache db chave ttl f (fn [_] true)))
  ([db chave ttl f guardar?]
   (com-cache db chave ttl f guardar? nil))
  ([db chave ttl f guardar? codec]
   (if (or (:tx-conexao db) (not (cache/ativo? (:cache db))))
     (f)
     (cache/buscar! (:cache db) [(:url db) (:user db) chave]
                    (versao-cache db) ttl f guardar? codec))))

(defn executar!
  "Executa o comando `sql` (INSERT/UPDATE/DELETE) e devolve as linhas afetadas."
  [db sql params]
  (let [ps (preparar (or (:tx-conexao db) (conexao! db)) sql params)]
    (try
      (.executeUpdate ps)
      (finally (.close ps)))))

(defn executar-script!
  "Executa `sql` com várias instruções separadas por ';' (DDL de migração).
  Usa Statement simples: PreparedStatement não aceita múltiplos comandos."
  [db sql]
  (let [st (.createStatement (or (:tx-conexao db) (conexao! db)))]
    (try
      (.execute st sql)
      (finally (.close st)))))

(defn transacao
  "Executa (f db) numa transação JDBC: commit no sucesso, rollback e
  relançamento em qualquer exceção. Chamadas internas participam da transação
  externa (sem commit próprio). A conexão fica fixa: uma falha nunca reconecta
  no meio da operação. O descritor é usado por um processo single-thread."
  [db f]
  (if (:tx-conexao db)
    (f db)
    (let [conn (conexao! db)]
      (.setAutoCommit conn false)
      (try
        (let [resultado (f (assoc db :tx-conexao conn))]
          (.commit conn)
          resultado)
        (catch Throwable e
          (.rollback conn)
          (throw e))
        (finally
          (.setAutoCommit conn true))))))

(defn violacao-unicidade?
  "Verdadeiro se `e` é uma SQLException de chave única (SQLSTATE 23505)."
  [e]
  (and (instance? SQLException e) (= "23505" (.getSQLState e))))

(defn saudavel?
  "Verdadeiro quando o banco responde a SELECT 1."
  [db]
  (try
    (= 1 (:ok (consultar-um db "SELECT 1 AS ok" [])))
    (catch Exception _ false)))
