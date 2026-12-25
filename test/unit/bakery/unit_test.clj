;; bakery.unit-test — executa os testes unitários: as partes sem banco, Redis
;; nem Kafka. Cada test/unit/bakery/<caminho>_test.clj testa o namespace de
;; mesmo caminho em src/. Formatação, JSON, BigDecimal, PBKDF2, java.time e
;; zxing usam a JVM pela ponte --jvm-interop.
;; Sem System/exit nativo, falhas viram uma exceção não capturada (código 1).
(ns bakery.unit-test
  (:require [bakery.infra.cache-test :as cache-test]
            [bakery.controller.users-test :as controller-users-test]
            [bakery.db.migrations-test :as db-migrations-test]
            [bakery.util.money-test :as money-test]
            [bakery.util.documents-test :as documents-test]
            [bakery.util.format-test :as format-test]
            [bakery.http.cache-test :as http-cache-test]
            [bakery.http.request-test :as http-request-test]
            [bakery.http.response-test :as http-response-test]
            [bakery.http.router-test :as http-router-test]
            [bakery.util.json-test :as json-test]
            [bakery.observability.log-test :as log-test]
            [bakery.observability.metrics-test :as metrics-test]
            [bakery.model.preorder-test :as model-preorder-test]
            [bakery.model.store-test :as model-store-test]
            [bakery.model.order-test :as model-order-test]
            [bakery.model.product-test :as model-product-test]
            [bakery.model.promotion-test :as model-promotion-test]
            [bakery.model.report-test :as model-report-test]
            [bakery.model.user-test :as model-user-test]
            [bakery.model.sale-test :as model-sale-test]
            [bakery.util.pix-test :as pix-test]
            [bakery.util.qrcode-test :as qrcode-test]
            [bakery.repository.outbox-test :as repository-outbox-test]
            [bakery.http.routes-test :as routes-test]
            [bakery.util.security-test :as security-test]
            [bakery.services.ifood-test :as services-ifood-test]
            [bakery.services.sales-test :as services-sales-test]
            [bakery.observability.trace-test :as trace-test]
            [bakery.view.register-test :as view-register-test]
            [bakery.view.products-test :as view-products-test]
            [bakery.test-support :refer [finish]]))

(cache-test/run-tests)
(controller-users-test/run-tests)
(db-migrations-test/run-tests)
(money-test/run-tests)
(documents-test/run-tests)
(format-test/run-tests)
(http-cache-test/run-tests)
(http-request-test/run-tests)
(http-response-test/run-tests)
(http-router-test/run-tests)
(json-test/run-tests)
(log-test/run-tests)
(metrics-test/run-tests)
(model-preorder-test/run-tests)
(model-store-test/run-tests)
(model-order-test/run-tests)
(model-product-test/run-tests)
(model-promotion-test/run-tests)
(model-report-test/run-tests)
(model-user-test/run-tests)
(model-sale-test/run-tests)
(pix-test/run-tests)
(qrcode-test/run-tests)
(repository-outbox-test/run-tests)
(routes-test/run-tests)
(security-test/run-tests)
(services-ifood-test/run-tests)
(services-sales-test/run-tests)
(trace-test/run-tests)
(view-register-test/run-tests)
(view-products-test/run-tests)

(let [failures (finish)]
  (when (pos? failures)
    (throw (ex-info "testes unitários falharam" {:failures failures}))))
