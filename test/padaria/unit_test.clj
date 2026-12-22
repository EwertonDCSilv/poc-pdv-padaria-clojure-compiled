;; padaria.unit-test — executa os testes das partes sem banco nem Kafka.
;;
;; Formatação, JSON, BigDecimal, PBKDF2, java.time e zxing usam a JVM pela
;; ponte --jvm-interop.
;; Sem System/exit nativo, falhas viram uma exceção não capturada (código 1).
(ns padaria.unit-test
  (:require [padaria.caixa-test :as caixa-test]
            [padaria.encomendas-test :as encomendas-test]
            [padaria.gestao-test :as gestao-test]
            [padaria.http-test :as http-test]
            [padaria.pedidos-test :as pedidos-test]
            [padaria.produtos-test :as produtos-test]
            [padaria.rede-test :as rede-test]
            [padaria.teste :refer [concluir]]
            [padaria.trace-test :as trace-test]
            [padaria.usuarios-test :as usuarios-test]))

(http-test/testar)
(produtos-test/testar)
(usuarios-test/testar)
(pedidos-test/testar)
(caixa-test/testar)
(encomendas-test/testar)
(gestao-test/testar)
(rede-test/testar)
(trace-test/testar)

(let [falhas (concluir)]
  (when (pos? falhas)
    (throw (ex-info "testes unitários falharam" {:falhas falhas}))))
