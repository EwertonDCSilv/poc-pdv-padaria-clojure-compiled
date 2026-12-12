(ns probes.fase0.flyway
  (:require [sonda :refer [caso conferir]])
  (:import (java.sql DriverManager)
           (java.util Properties)
           (org.flywaydb.core Flyway)))

(def url (System/getenv "SONDA_JDBC_URL"))
(def usuario "padaria")
(def senha "padaria")

(defn preparar []
  (with-open [c (DriverManager/getConnection url usuario senha)
              sql (.createStatement c)]
    (.execute sql "CREATE SCHEMA sonda_flyway")
    (.execute sql "CREATE TABLE sonda_flyway.exemplo (id integer PRIMARY KEY)")
    (.execute sql "INSERT INTO sonda_flyway.exemplo VALUES (1)")))

(caso "Flyway aplica V5 sobre baseline V4 e migra uma única vez"
      #(let [props (doto (Properties.)
                     (.setProperty "flyway.url" url)
                     (.setProperty "flyway.user" usuario)
                     (.setProperty "flyway.password" senha)
                     (.setProperty "flyway.schemas" "sonda_flyway")
                     (.setProperty "flyway.locations" (str "filesystem:" (System/getenv "SONDA_FLYWAY_SQL")))
                     (.setProperty "flyway.baselineOnMigrate" "true")
                     (.setProperty "flyway.baselineVersion" "4"))
             flyway (.load (.configuration (Flyway/configure) props))]
         (preparar)
         (.migrate flyway)
         (.migrate flyway)
         (with-open [c (DriverManager/getConnection url usuario senha)
                     sql (.createStatement c)
                     rs (.executeQuery sql
                          (str "SELECT (SELECT valor FROM sonda_flyway.exemplo WHERE id=1),"
                               " string_agg(version, ',' ORDER BY installed_rank)"
                               " FROM sonda_flyway.flyway_schema_history"
                               " WHERE success AND version IS NOT NULL"))]
           (.next rs)
           (conferir ["preservado" "4,5"] [(.getString rs 1) (.getString rs 2)]))))
