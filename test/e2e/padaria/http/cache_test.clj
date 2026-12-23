;; padaria.http.cache-test — e2e de padaria.http.cache. Redis real: corpo das respostas HTTP em cache.
(ns padaria.http.cache-test
  (:require [padaria.infra.cache :as cache]
            [padaria.http.cache :as http-cache]
            [padaria.teste :refer [verificar]]))

(defn- testar-corpo-http [cfg]
  (let [a (cache/criar cfg)
        b (cache/criar cfg)
        n (atom 0)
        resposta {:status 200 :headers {:content-type "application/json"}
                  :body "{\"ação\":\"🥐\"}\n\u0000"}
        codec [http-cache/codificar http-cache/decodificar]
        calcular #(do (swap! n inc) resposta)
        ler #(cache/buscar! % :corpo-http "1" 5000 calcular http-cache/guardar? codec)
        chave (cache/chave (:cache-prefixo cfg) :corpo-http "1")]
    (try
      (verificar "resposta HTTP consultada na origem" resposta (ler a))
      (verificar "Redis preserva corpo bruto com Unicode e NUL" resposta (ler b))
      (verificar "segundo cliente atende pelo cache HTTP" 1 @n)
      (.psetex @(:cliente a) chave 5000 "entrada truncada")
      (verificar "entrada inválida consulta a origem" resposta (ler b))
      (verificar "entrada inválida é substituída sem suspender o Redis" resposta (ler a))
      (verificar "apenas um recálculo após entrada inválida" 2 @n)
      (finally (cache/fechar! a) (cache/fechar! b)))))

(defn testar
  "Executa os testes e2e de padaria.http.cache com a configuração `cfg`."
  [cfg]
  (testar-corpo-http cfg))
