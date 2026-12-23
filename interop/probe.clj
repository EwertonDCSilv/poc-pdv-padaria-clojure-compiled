;; sonda — utilitário das sondas de interoperabilidade Java.
;;
;; Cada caso roda isolado num try: imprime OK com o valor obtido ou FALHA com a
;; exceção. Erros de compilação não chegam aqui: o runner os registra por arquivo.
(ns probe)

(defn reconcile
  "Devolve o valor observado ou lança uma exceção se ele divergir do esperado."
  [expected observed]
  (when-not (= expected observed)
    (throw (ex-info "resultado inesperado" {:expected expected :observed observed})))
  observed)

(defn- describe
  [e]
  (if (map? e)
    (pr-str e)
    (let [data (ex-data e)]
      (str (or (ex-message e) (str e)) (if data (str " " (pr-str data)) "")))))

(defn check-case
  "Executa (f) e imprime `OK | nome | valor` ou `FAILURE | nome | erro`."
  [name f]
  (try
    (println (str "OK    | " name " | " (pr-str (f))))
    (catch Throwable e
      (println (str "FAILURE | " name " | " (describe e)))))
  (flush))
