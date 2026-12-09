;; into [] sobre um java.util.List encerra o processo (fatal).
(ns fatais.into-em-handle)
(println (try (into [] (java.util.List/of "a" "b")) (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
