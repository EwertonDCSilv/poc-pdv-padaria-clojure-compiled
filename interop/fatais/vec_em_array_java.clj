;; vec sobre um int[] devolvido pelo Java encerra o processo (fatal).
(ns fatais.vec-em-array-java)
(println (try (vec (.toCharArray "ab"))
              (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
