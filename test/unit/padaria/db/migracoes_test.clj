;; padaria.db.migracoes-test — testes unitários de padaria.db.migracoes.
(ns padaria.db.migracoes-test
  (:require [padaria.db.migracoes :as migracoes]
            [padaria.teste :refer [verificar]])
  (:import (java.nio.file Files FileSystems)))

(defn- versoes-dos-arquivos
  "Versões dos V<n>__*.sql de `dir`, em ordem. DirectoryStream + iterator: a
  ponte não converte arrays nem coleções Java em seq. O Path vem de
  FileSystems/getPath: `(.toPath (File. dir))` devolve um objeto nativo que a
  ponte não passa à JVM (LIMITACOES.md, seção 5)."
  [dir]
  (with-open [ds (Files/newDirectoryStream (.getPath (FileSystems/getDefault) dir (into-array String [])))]
    (let [it (.iterator ds)]
      (loop [acc []]
        (if (.hasNext it)
          (let [nome (str (.getFileName (.next it)))
                m (re-matches #"V(\d+)__.+\.sql" nome)]
            (recur (if m (conj acc (Long/parseLong (second m))) acc)))
          (vec (sort acc)))))))

(defn- testar-migracoes []
  (let [versoes (versoes-dos-arquivos (migracoes/local))]
    (verificar "arquivos V1..Vn contíguos e sem repetição" (vec (range 1 (inc (count versoes)))) versoes)
    (verificar "versao-atual acompanha o último arquivo" migracoes/versao-atual (last versoes))))

(defn testar
  "Executa os testes de padaria.db.migracoes."
  []
  (testar-migracoes))
