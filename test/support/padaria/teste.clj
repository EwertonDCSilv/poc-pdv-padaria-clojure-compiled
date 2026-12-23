;; padaria.teste — verificador mínimo, pois clojure.test ainda não é suportado
;; pelo compilador nativo. Conta falhas num atom e imprime cada divergência.
(ns padaria.teste)

(def ^:private resultado (atom {:ok 0 :falhas 0}))

(defn verificar
  "Registra o caso `nome`: passa quando `obtido` = `esperado`."
  [nome esperado obtido]
  (if (= esperado obtido)
    (swap! resultado update :ok inc)
    (do (swap! resultado update :falhas inc)
        (println "FALHA:" nome)
        (println "  esperado:" (pr-str esperado))
        (println "  obtido:  " (pr-str obtido)))))

(defn concluir
  "Imprime o resumo e devolve o número de falhas."
  []
  (let [{:keys [ok falhas]} @resultado]
    (println (str ok " verificações ok, " falhas " falhas"))
    falhas))
