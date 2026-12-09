;; Aritmética nativa (+) com um handle BigDecimal encerra o processo (fatal).
(ns fatais.aritmetica-com-bigdecimal)
(println (try (+ 1 (java.math.BigDecimal. "1.5")) (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
