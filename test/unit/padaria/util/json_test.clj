;; padaria.util.json-test — testes unitários de padaria.json.
(ns padaria.util.json-test
  (:require [clojure.string :as str]
            [padaria.util.json :as json]
            [padaria.teste :refer [verificar]]))

(defn- testar-json []
  (verificar "leitura: objeto, array, inteiro, fração e nulos"
             {:a [1 "dois" true nil] :b {:c "4.50"}}
             (json/ler "{\"a\":[1,\"dois\",true,null],\"b\":{\"c\":4.50}}"))
  (verificar "escrita com BigDecimal exato" "{\"preco\":4.50,\"tags\":[\"x\"]}"
             (json/escrever {:preco (json/decimal "4.50") :tags ["x"]}))
  (verificar "JSON malformado lança exceção do Jackson" "JsonEOFException"
             (try (json/ler "{\"a\":")
                  "não lançou"
                  (catch Exception e (last (str/split (.getName (.getClass e)) #"\."))))))

(defn testar
  "Executa os testes de padaria.json."
  []
  (testar-json))
