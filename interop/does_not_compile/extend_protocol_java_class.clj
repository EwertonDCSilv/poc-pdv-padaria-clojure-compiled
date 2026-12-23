;; extend-protocol a uma classe da ponte JVM (ADR-0024 prevê; ainda não entregue).
(ns does-not-compile.extend-protocol-class-java)
(defprotocol Labelable (label [x]))
(extend-protocol Labelable java.util.Date (label [_] "data"))
(println (label (java.util.Date. 0)))
