;; seq sobre um Iterable Java (JsonNode) encerra o processo com erro fatal
;; não capturável, mesmo dentro de try/catch Throwable.
(ns fatais.seq-em-handle
  (:import (com.fasterxml.jackson.databind ObjectMapper)))
(println (try (count (seq (.readTree (ObjectMapper.) "[1,2]")))
              (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
