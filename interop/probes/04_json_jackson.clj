(ns probes.04-json-jackson
  (:require [probe :refer [check-case]])
  (:import (com.fasterxml.jackson.databind ObjectMapper JsonNode)
           (com.fasterxml.jackson.core JsonProcessingException)
           (java.math BigDecimal)))

(def json "{\"id\":\"abc\",\"total\":12.5,\"qtd\":3,\"ok\":true,\"itens\":[{\"nome\":\"Pão\"},{\"nome\":\"Café\"}],\"nulo\":null}")

(defn tree [] (.readTree (ObjectMapper.) json))

(check-case "readTree + .path + .asText" #(.asText (.path (tree) "id")))
(check-case ".get(String) + .asLong" #(.asLong (.get (tree) "qty")))
(check-case ".decimalValue -> BigDecimal" #(str (.decimalValue (.get (tree) "total"))))
(check-case ".asDouble" #(.asDouble (.get (tree) "total")))
(check-case ".asBoolean" #(.asBoolean (.get (tree) "ok")))
(check-case ".get(int) em array (long nativo -> int)" #(.asText (.get (.get (.get (tree) "items") 1) "name")))
(check-case ".size de array" #(.size (.get (tree) "items")))
(check-case ".isNull / .isMissingNode" #(let [a (tree)] [(.isNull (.get a "null")) (.isMissingNode (.path a "x"))]))
(check-case ".get de campo ausente -> nil" #(nil? (.get (tree) "missing")))
(check-case "iterar array via .elements" #(let [it (.elements (.get (tree) "items"))]
                                     (loop [acc []] (if (.hasNext it) (recur (conj acc (.asText (.path (.next it) "name")))) acc))))
(check-case "createObjectNode .put String" #(str (.put (.createObjectNode (ObjectMapper.)) "name" "Pão")))
(check-case ".put long (sobrecarga int/long/Long...)" #(str (.put (.createObjectNode (ObjectMapper.)) "qty" 3)))
(check-case ".put double" #(str (.put (.createObjectNode (ObjectMapper.)) "price" 4.5)))
(check-case ".put BigDecimal" #(str (.put (.createObjectNode (ObjectMapper.)) "price" (BigDecimal. "4.50"))))
(check-case ".put boolean" #(str (.put (.createObjectNode (ObjectMapper.)) "ok" true)))
(check-case ".putArray + .add + .addObject" #(let [o (.createObjectNode (ObjectMapper.))
                                             arr (.putArray o "items")]
                                         (.add arr "x")
                                         (.put (.addObject arr) "name" "y")
                                         (str o)))
(check-case "writeValueAsString de mapa nativo" #(.writeValueAsString (ObjectMapper.) {"a" 1 "b" [1 2]}))
(check-case "writeValueAsString de vetor nativo" #(.writeValueAsString (ObjectMapper.) ["a" 1]))
(check-case "JSON malformado -> catch JsonProcessingException"
      #(try (.readTree (ObjectMapper.) "{oops") :no-error
            (catch JsonProcessingException e (str "capturado: " (subs (.getOriginalMessage e) 0 20)))))
(check-case "instance? JsonNode" #(instance? JsonNode (tree)))
