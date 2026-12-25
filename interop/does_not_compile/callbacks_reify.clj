;; Callbacks para o Java: reify de interfaces Java (Runnable, Function,
;; Callback do Kafka) não é suportado; só clojure.lang.IReduceInit.
(ns does-not-compile.callbacks-reify)
(println (reify Runnable (run [_] 1)))
(println (reify java.util.function.Function (apply [_ x] x)))
(println (proxy [Object] [] (toString [] "x")))
