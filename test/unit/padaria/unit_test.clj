;; padaria.unit-test — executa os testes unitários: as partes sem banco, Redis
;; nem Kafka. Cada test/unit/padaria/<caminho>_test.clj testa o namespace de
;; mesmo caminho em src/. Formatação, JSON, BigDecimal, PBKDF2, java.time e
;; zxing usam a JVM pela ponte --jvm-interop.
;; Sem System/exit nativo, falhas viram uma exceção não capturada (código 1).
(ns padaria.unit-test
  (:require [padaria.infra.cache-test :as cache-test]
            [padaria.controller.usuarios-test :as controller-usuarios-test]
            [padaria.db.migracoes-test :as db-migracoes-test]
            [padaria.util.dinheiro-test :as dinheiro-test]
            [padaria.util.documentos-test :as documentos-test]
            [padaria.util.formato-test :as formato-test]
            [padaria.http.cache-test :as http-cache-test]
            [padaria.http.request-test :as http-request-test]
            [padaria.http.response-test :as http-response-test]
            [padaria.http.router-test :as http-router-test]
            [padaria.util.json-test :as json-test]
            [padaria.observabilidade.log-test :as log-test]
            [padaria.observabilidade.metricas-test :as metricas-test]
            [padaria.model.encomenda-test :as model-encomenda-test]
            [padaria.model.loja-test :as model-loja-test]
            [padaria.model.pedido-test :as model-pedido-test]
            [padaria.model.produto-test :as model-produto-test]
            [padaria.model.promocao-test :as model-promocao-test]
            [padaria.model.relatorio-test :as model-relatorio-test]
            [padaria.model.usuario-test :as model-usuario-test]
            [padaria.model.venda-test :as model-venda-test]
            [padaria.util.pix-test :as pix-test]
            [padaria.util.qrcode-test :as qrcode-test]
            [padaria.repository.outbox-test :as repository-outbox-test]
            [padaria.http.routes-test :as routes-test]
            [padaria.util.seguranca-test :as seguranca-test]
            [padaria.services.ifood-test :as services-ifood-test]
            [padaria.services.vendas-test :as services-vendas-test]
            [padaria.observabilidade.trace-test :as trace-test]
            [padaria.view.caixa-test :as view-caixa-test]
            [padaria.view.produtos-test :as view-produtos-test]
            [padaria.teste :refer [concluir]]))

(cache-test/testar)
(controller-usuarios-test/testar)
(db-migracoes-test/testar)
(dinheiro-test/testar)
(documentos-test/testar)
(formato-test/testar)
(http-cache-test/testar)
(http-request-test/testar)
(http-response-test/testar)
(http-router-test/testar)
(json-test/testar)
(log-test/testar)
(metricas-test/testar)
(model-encomenda-test/testar)
(model-loja-test/testar)
(model-pedido-test/testar)
(model-produto-test/testar)
(model-promocao-test/testar)
(model-relatorio-test/testar)
(model-usuario-test/testar)
(model-venda-test/testar)
(pix-test/testar)
(qrcode-test/testar)
(repository-outbox-test/testar)
(routes-test/testar)
(seguranca-test/testar)
(services-ifood-test/testar)
(services-vendas-test/testar)
(trace-test/testar)
(view-caixa-test/testar)
(view-produtos-test/testar)

(let [falhas (concluir)]
  (when (pos? falhas)
    (throw (ex-info "testes unitários falharam" {:falhas falhas}))))
