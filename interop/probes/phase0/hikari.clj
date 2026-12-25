(ns probes.phase0.hikari
  (:require [probe :refer [check-case reconcile]])
  (:import (com.zaxxer.hikari HikariConfig HikariDataSource)
           (java.sql DriverManager)
           (java.util.concurrent TimeUnit)))

(def url (System/getenv "PROBE_JDBC_URL"))
(def user "bakery")
(def password "bakery")

(defn backend [ds]
  (with-open [c (.getConnection ds)
              sql (.createStatement c)
              rs (.executeQuery sql "SELECT pg_backend_pid()")]
    (.next rs)
    (.getInt rs 1)))

(check-case "HikariCP descarta conexão encerrada pelo PostgreSQL"
      #(let [config (doto (HikariConfig.)
                      (.setJdbcUrl url)
                      (.setUsername user)
                      (.setPassword password)
                      (.setMaximumPoolSize 2)
                      (.setMinimumIdle 0)
                      (.setConnectionTimeout 3000)
                      (.setValidationTimeout 1000))
             pool (HikariDataSource. config)]
         (with-open [ds pool]
           (let [pid (backend ds)]
             (reconcile true (pos? pid))
             (with-open [c (DriverManager/getConnection url user password)
                         sql (.prepareStatement c "SELECT pg_terminate_backend(?)")]
               (.setInt sql 1 pid)
               (with-open [rs (.executeQuery sql)]
                 (.next rs)
                 (reconcile true (.getBoolean rs 1))))
             ;; Hikari pode pular a validação de conexões recém-devolvidas.
             (.sleep TimeUnit/MILLISECONDS 600)
             (let [new (backend ds)]
               (reconcile true (and (pos? new) (not= pid new))))))
         (reconcile true (.isClosed pool))))
