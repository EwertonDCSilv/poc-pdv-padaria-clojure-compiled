(ns probes.08-jdbc-excecoes
  (:require [sonda :refer [caso]])
  (:import (java.sql DriverManager SQLException Statement)))

(defn conn [] (DriverManager/getConnection "jdbc:postgresql://127.0.0.1:5544/padaria" "padaria" "padaria"))

(caso "SQLException .getSQLState (violação de unicidade = 23505)"
      #(let [c (conn)]
         (try
           (.execute (.createStatement c) "CREATE TEMP TABLE t (id int primary key)")
           (.execute (.createStatement c) "INSERT INTO t VALUES (1)")
           (.execute (.createStatement c) "INSERT INTO t VALUES (1)")
           :sem-erro
           (catch SQLException e (.getSQLState e))
           (finally (.close c)))))
(caso "ex-message em exceção Java" #(try (Integer/parseInt "x") (catch Exception e (ex-message e))))
(caso "ex-data em exceção Java" #(try (Integer/parseInt "x") (catch Exception e (ex-data e))))
(caso ".getCause encadeado" #(try (throw (RuntimeException. "fora" (IllegalStateException. "dentro")))
                                 (catch RuntimeException e (.getMessage (.getCause e)))))
(caso "throw de exceção Java criada no nativo" #(try (throw (IllegalArgumentException. "ruim"))
                                                     (catch IllegalArgumentException e (.getMessage e))))
(caso "transação setAutoCommit/rollback"
      #(let [c (conn)]
         (try
           (.setAutoCommit c false)
           (.execute (.createStatement c) "CREATE TEMP TABLE tx (v int)")
           (.execute (.createStatement c) "INSERT INTO tx VALUES (1)")
           (.rollback c)
           (.setAutoCommit c true)
           (.execute (.createStatement c) "CREATE TEMP TABLE tx (v int)")
           :rollback-desfez-create
           (finally (.close c)))))
(caso "executeBatch devolve int[]"
      #(let [c (conn)]
         (try
           (.execute (.createStatement c) "CREATE TEMP TABLE b (v int)")
           (let [ps (.prepareStatement c "INSERT INTO b VALUES (?)")]
             (.setInt ps 1 1) (.addBatch ps)
             (.setInt ps 1 2) (.addBatch ps)
             (alength (.executeBatch ps)))
           (finally (.close c)))))
(caso "getGeneratedKeys com Statement/RETURN_GENERATED_KEYS"
      #(let [c (conn)]
         (try
           (.execute (.createStatement c) "CREATE TEMP TABLE g (id serial primary key, v int)")
           (let [ps (.prepareStatement c "INSERT INTO g (v) VALUES (1)" Statement/RETURN_GENERATED_KEYS)]
             (.executeUpdate ps)
             (let [rs (.getGeneratedKeys ps)] (.next rs) (.getLong rs 1)))
           (finally (.close c)))))
(caso "getObject NUMERIC -> handle BigDecimal"
      #(let [c (conn)]
         (try (let [rs (.executeQuery (.createStatement c) "SELECT 9.90::numeric AS p")]
                (.next rs)
                (let [v (.getObject rs "p")] [(str v) (number? v)]))
              (finally (.close c)))))
(caso "getTimestamp -> toInstant"
      #(let [c (conn)]
         (try (let [rs (.executeQuery (.createStatement c) "SELECT TIMESTAMPTZ '2026-12-09 12:00:00+00' AS t")]
                (.next rs)
                (str (.toInstant (.getTimestamp rs "t"))))
              (finally (.close c)))))
(caso "with-open em Connection" #(with-open [c (conn)] (.isValid c 1)))
(caso "setObject nil" #(with-open [c (conn)]
                         (let [ps (.prepareStatement c "SELECT ?::text IS NULL AS n")]
                           (.setObject ps 1 nil)
                           (let [rs (.executeQuery ps)] (.next rs) (.getBoolean rs "n")))))
