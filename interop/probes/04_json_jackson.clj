(ns probes.04-json-jackson
  (:require [sonda :refer [caso]])
  (:import (com.fasterxml.jackson.databind ObjectMapper JsonNode)
           (com.fasterxml.jackson.core JsonProcessingException)
           (java.math BigDecimal)))

(def json "{\"id\":\"abc\",\"total\":12.5,\"qtd\":3,\"ok\":true,\"itens\":[{\"nome\":\"Pão\"},{\"nome\":\"Café\"}],\"nulo\":null}")

(defn arvore [] (.readTree (ObjectMapper.) json))

(caso "readTree + .path + .asText" #(.asText (.path (arvore) "id")))
(caso ".get(String) + .asLong" #(.asLong (.get (arvore) "qtd")))
(caso ".decimalValue -> BigDecimal" #(str (.decimalValue (.get (arvore) "total"))))
(caso ".asDouble" #(.asDouble (.get (arvore) "total")))
(caso ".asBoolean" #(.asBoolean (.get (arvore) "ok")))
(caso ".get(int) em array (long nativo -> int)" #(.asText (.get (.get (.get (arvore) "itens") 1) "nome")))
(caso ".size de array" #(.size (.get (arvore) "itens")))
(caso ".isNull / .isMissingNode" #(let [a (arvore)] [(.isNull (.get a "nulo")) (.isMissingNode (.path a "x"))]))
(caso ".get de campo ausente -> nil" #(nil? (.get (arvore) "inexistente")))
(caso "iterar array via .elements" #(let [it (.elements (.get (arvore) "itens"))]
                                     (loop [acc []] (if (.hasNext it) (recur (conj acc (.asText (.path (.next it) "nome")))) acc))))
(caso "createObjectNode .put String" #(str (.put (.createObjectNode (ObjectMapper.)) "nome" "Pão")))
(caso ".put long (sobrecarga int/long/Long...)" #(str (.put (.createObjectNode (ObjectMapper.)) "qtd" 3)))
(caso ".put double" #(str (.put (.createObjectNode (ObjectMapper.)) "preco" 4.5)))
(caso ".put BigDecimal" #(str (.put (.createObjectNode (ObjectMapper.)) "preco" (BigDecimal. "4.50"))))
(caso ".put boolean" #(str (.put (.createObjectNode (ObjectMapper.)) "ok" true)))
(caso ".putArray + .add + .addObject" #(let [o (.createObjectNode (ObjectMapper.))
                                             arr (.putArray o "itens")]
                                         (.add arr "x")
                                         (.put (.addObject arr) "nome" "y")
                                         (str o)))
(caso "writeValueAsString de mapa nativo" #(.writeValueAsString (ObjectMapper.) {"a" 1 "b" [1 2]}))
(caso "writeValueAsString de vetor nativo" #(.writeValueAsString (ObjectMapper.) ["a" 1]))
(caso "JSON malformado -> catch JsonProcessingException"
      #(try (.readTree (ObjectMapper.) "{oops") :sem-erro
            (catch JsonProcessingException e (str "capturado: " (subs (.getOriginalMessage e) 0 20)))))
(caso "instance? JsonNode" #(instance? JsonNode (arvore)))
