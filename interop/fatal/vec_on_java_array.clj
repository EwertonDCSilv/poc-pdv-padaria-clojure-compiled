;; vec sobre um int[] devolvido pelo Java encerra o processo (fatal).
(ns fatal.vec-on-java-array)
(println (try (vec (.toCharArray "ab"))
              (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
