(ns probes.fase0.hikari
  (:require [sonda :refer [caso conferir]])
  (:import (com.zaxxer.hikari HikariConfig HikariDataSource)
           (java.sql DriverManager)
           (java.util.concurrent TimeUnit)))

(def url (System/getenv "SONDA_JDBC_URL"))
(def usuario "padaria")
(def senha "padaria")

(defn backend [ds]
  (with-open [c (.getConnection ds)
              sql (.createStatement c)
              rs (.executeQuery sql "SELECT pg_backend_pid()")]
    (.next rs)
    (.getInt rs 1)))

(caso "HikariCP descarta conexão encerrada pelo PostgreSQL"
      #(let [config (doto (HikariConfig.)
                      (.setJdbcUrl url)
                      (.setUsername usuario)
                      (.setPassword senha)
                      (.setMaximumPoolSize 2)
                      (.setMinimumIdle 0)
                      (.setConnectionTimeout 3000)
                      (.setValidationTimeout 1000))
             pool (HikariDataSource. config)]
         (with-open [ds pool]
           (let [pid (backend ds)]
             (conferir true (pos? pid))
             (with-open [c (DriverManager/getConnection url usuario senha)
                         sql (.prepareStatement c "SELECT pg_terminate_backend(?)")]
               (.setInt sql 1 pid)
               (with-open [rs (.executeQuery sql)]
                 (.next rs)
                 (conferir true (.getBoolean rs 1))))
             ;; Hikari pode pular a validação de conexões recém-devolvidas.
             (.sleep TimeUnit/MILLISECONDS 600)
             (let [novo (backend ds)]
               (conferir true (and (pos? novo) (not= pid novo))))))
         (conferir true (.isClosed pool))))
