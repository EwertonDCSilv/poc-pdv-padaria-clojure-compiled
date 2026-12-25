;; Classes Java como valores de primeira classe (argumento de método).
(ns does-not-compile.class-as-value
  (:import (java.math RoundingMode)))
(println java.util.Date)
(println (Enum/valueOf RoundingMode "HALF_UP"))
(println (.readValue (com.fasterxml.jackson.databind.ObjectMapper.) "{}" java.util.Map))
