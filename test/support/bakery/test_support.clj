;; bakery.test-support — verificador mínimo, pois clojure.test ainda não é suportado
;; pelo compilador nativo. Conta falhas num atom e imprime cada divergência.
(ns bakery.test-support)

(def ^:private result (atom {:ok 0 :failures 0}))

(defn check
  "Registra o caso `name`: passa quando `obtained` = `expected`."
  [name expected obtained]
  (if (= expected obtained)
    (swap! result update :ok inc)
    (do (swap! result update :failures inc)
        (println "FAILURE:" name)
        (println "  esperado:" (pr-str expected))
        (println "  obtido:  " (pr-str obtained)))))

(defn finish
  "Imprime o resumo e devolve o número de falhas."
  []
  (let [{:keys [ok failures]} @result]
    (println (str ok " verificações ok, " failures " falhas"))
    failures))
