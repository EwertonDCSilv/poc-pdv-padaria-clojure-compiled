(ns probes.phase0.flyway
  (:require [probe :refer [check-case reconcile]])
  (:import (java.sql DriverManager)
           (java.util Properties)
           (org.flywaydb.core Flyway)))

(def url (System/getenv "PROBE_JDBC_URL"))
(def user "bakery")
(def password "bakery")

(defn prepare []
  (with-open [c (DriverManager/getConnection url user password)
              sql (.createStatement c)]
    (.execute sql "CREATE SCHEMA probe_flyway")
    (.execute sql "CREATE TABLE probe_flyway.example (id integer PRIMARY KEY)")
    (.execute sql "INSERT INTO probe_flyway.example VALUES (1)")))

(check-case "Flyway aplica V5 sobre baseline V4 e migra uma única vez"
      #(let [props (doto (Properties.)
                     (.setProperty "flyway.url" url)
                     (.setProperty "flyway.user" user)
                     (.setProperty "flyway.password" password)
                     (.setProperty "flyway.schemas" "probe_flyway")
                     (.setProperty "flyway.locations" (str "filesystem:" (System/getenv "PROBE_FLYWAY_SQL")))
                     (.setProperty "flyway.baselineOnMigrate" "true")
                     (.setProperty "flyway.baselineVersion" "4"))
             flyway (.load (.configuration (Flyway/configure) props))]
         (prepare)
         (.migrate flyway)
         (.migrate flyway)
         (with-open [c (DriverManager/getConnection url user password)
                     sql (.createStatement c)
                     rs (.executeQuery sql
                          (str "SELECT (SELECT value FROM probe_flyway.example WHERE id=1),"
                               " string_agg(version, ',' ORDER BY installed_rank)"
                               " FROM probe_flyway.flyway_schema_history"
                               " WHERE success AND version IS NOT NULL"))]
           (.next rs)
           (reconcile ["preserved" "4,5"] [(.getString rs 1) (.getString rs 2)]))))
