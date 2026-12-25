;; Funções e macros do clojure.core comuns em código de interop que o
;; compilador ainda não resolve.
(ns does-not-compile.missing-core)
(println (into-array String ["a"]))
(println (bigdec "1.5"))
(println (map (memfn toUpperCase) ["a"]))
(println (hash "x"))
(println (cast String "x"))
(println (promise))
(println (agent 0))
(println (locking :x 1))
(let [p (java.awt.Point. 1 1)] (set! (.-x p) 9))
