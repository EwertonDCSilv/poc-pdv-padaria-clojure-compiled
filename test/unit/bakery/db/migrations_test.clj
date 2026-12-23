;; bakery.db.migrations-test — testes unitários de bakery.db.migrations.
(ns bakery.db.migrations-test
  (:require [bakery.db.migrations :as migrations]
            [bakery.test-support :refer [check]])
  (:import (java.nio.file Files FileSystems)))

(defn- file-versions
  "Versões dos V<n>__*.sql de `dir`, em ordem. DirectoryStream + iterator: a
  ponte não converte arrays nem coleções Java em seq. O Path vem de
  FileSystems/getPath: `(.toPath (File. dir))` devolve um objeto nativo que a
  ponte não passa à JVM (LIMITATIONS.md, seção 5)."
  [dir]
  (with-open [ds (Files/newDirectoryStream (.getPath (FileSystems/getDefault) dir (into-array String [])))]
    (let [it (.iterator ds)]
      (loop [acc []]
        (if (.hasNext it)
          (let [name (str (.getFileName (.next it)))
                m (re-matches #"V(\d+)__.+\.sql" name)]
            (recur (if m (conj acc (Long/parseLong (second m))) acc)))
          (vec (sort acc)))))))

(defn- test-migrations []
  (let [versions (file-versions (migrations/local))]
    (check "arquivos V1..Vn contíguos e sem repetição" (vec (range 1 (inc (count versions)))) versions)
    (check "current-version acompanha o último arquivo" migrations/current-version (last versions))))

(defn run-tests
  "Executa os testes de bakery.db.migrations."
  []
  (test-migrations))
