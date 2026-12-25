;; doseq sobre um java.util.List encerra o processo (fatal).
(ns fatal.doseq-in-handle)
(println (try (doseq [x (java.util.List/of "a" "b")] (println x)) (catch Throwable e (str "capturado: " e))))
(println "não deveria chegar aqui se for fatal")
