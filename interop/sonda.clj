;; sonda — utilitário das sondas de interoperabilidade Java.
;;
;; Cada caso roda isolado num try: imprime OK com o valor obtido ou FALHA com a
;; exceção. Erros de compilação não chegam aqui: o runner os registra por arquivo.
(ns sonda)

(defn conferir
  "Devolve o valor observado ou lança uma exceção se ele divergir do esperado."
  [esperado observado]
  (when-not (= esperado observado)
    (throw (ex-info "resultado inesperado" {:esperado esperado :observado observado})))
  observado)

(defn- descrever
  [e]
  (if (map? e)
    (pr-str e)
    (let [dados (ex-data e)]
      (str (or (ex-message e) (str e)) (if dados (str " " (pr-str dados)) "")))))

(defn caso
  "Executa (f) e imprime `OK | nome | valor` ou `FALHA | nome | erro`."
  [nome f]
  (try
    (println (str "OK    | " nome " | " (pr-str (f))))
    (catch Throwable e
      (println (str "FALHA | " nome " | " (descrever e)))))
  (flush))
