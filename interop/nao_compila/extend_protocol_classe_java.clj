;; extend-protocol a uma classe da ponte JVM (ADR-0024 prevê; ainda não entregue).
(ns nao-compila.extend-protocol-classe-java)
(defprotocol Rotulavel (rotulo [x]))
(extend-protocol Rotulavel java.util.Date (rotulo [_] "data"))
(println (rotulo (java.util.Date. 0)))
