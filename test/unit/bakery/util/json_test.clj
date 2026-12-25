;; bakery.util.json-test — testes unitários de bakery.json.
(ns bakery.util.json-test
  (:require [clojure.string :as str]
            [bakery.util.json :as json]
            [bakery.test-support :refer [check]]))

(defn- test-json []
  (check "leitura: objeto, array, inteiro, fração e nulos"
             {:a [1 "dois" true nil] :b {:c "4.50"}}
             (json/parse "{\"a\":[1,\"dois\",true,null],\"b\":{\"c\":4.50}}"))
  (check "escrita com BigDecimal exato" "{\"price\":4.50,\"tags\":[\"x\"]}"
             (json/write {:price (json/decimal "4.50") :tags ["x"]}))
  (check "JSON malformado lança exceção do Jackson" "JsonEOFException"
             (try (json/parse "{\"a\":")
                  "não lançou"
                  (catch Exception e (last (str/split (.getName (.getClass e)) #"\."))))))

(defn run-tests
  "Executa os testes de bakery.json."
  []
  (test-json))
