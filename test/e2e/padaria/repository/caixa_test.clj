;; padaria.repository.caixa-test — e2e de padaria.repository.caixa. PostgreSQL real: lock do caixa aberto.
(ns padaria.repository.caixa-test
  (:require [padaria.db.postgres :as pg]
            [padaria.repository.caixa :as caixas]
            [padaria.teste :refer [verificar]])
  (:import (java.util UUID)))

(defn- testar-lock [cfg]
  (let [a (pg/criar cfg) b (pg/criar cfg)
        loja (:id (pg/consultar-um a "SELECT min(id) AS id FROM lojas" []))
        terminal (:id (pg/consultar-um a "INSERT INTO terminais (loja_id, nome) VALUES (?, ?) RETURNING id"
                                      [loja (str "cache-" (subs (str (UUID/randomUUID)) 0 12))]))
        id (caixas/abrir! a terminal nil "0.00")]
    (try
      (pg/transacao a
                    (fn [tx]
                      (caixas/travar-aberto! tx id)
                      (verificar "lock impede alteração concorrente do caixa" :bloqueado
                                 (try
                                   (pg/transacao b
                                                 (fn [outro]
                                                   (pg/executar-script! outro "SET LOCAL lock_timeout = '100ms'")
                                                   (caixas/travar-aberto! outro id)))
                                   :indevido
                                   (catch Exception e
                                     (if (= "55P03" (.getSQLState e)) :bloqueado :outro-erro))))))
      (verificar "lock libera ao terminar transação" id
                 (:id (pg/transacao b #(caixas/travar-aberto! % id))))
      (finally
        (pg/executar! a "DELETE FROM caixas WHERE id = ?" [id])
        (pg/executar! a "DELETE FROM terminais WHERE id = ?" [terminal])
        (pg/fechar! a) (pg/fechar! b)))))

(defn testar
  "Executa os testes e2e de padaria.repository.caixa com a configuração `cfg`."
  [cfg]
  (testar-lock cfg))
