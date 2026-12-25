;; Aritmética nativa (+) com um handle BigDecimal encerra o processo (fatal).
(ns fatal.arithmetic-with-bigdecimal)
(println (try (+ 1 (java.math.BigDecimal. "1.5")) (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
