;; padaria.ifood-sim — simulador do gateway iFood: publica pedidos de teste no
;; tópico ifood.pedidos.
;;
;; Uso: ifood-sim [quantidade] [--invalido]
;;   quantidade  pedidos válidos a publicar (padrão 1)
;;   --invalido  publica também uma mensagem malformada (vai para a DLQ)
;; Os itens são sorteados dos produtos cadastrados (externalCode = id).
(ns padaria.ifood-sim
  (:require [padaria.infra.config :as config]
            [padaria.db.postgres :as pg]
            [padaria.infra.eventos :as eventos]
            [padaria.services.ifood :as ifood]
            [padaria.repository.lojas :as lojas]
            [padaria.repository.produtos :as produtos]))

(defn- quantidade
  [args]
  (if-let [n (first (filter #(re-matches #"\d+" %) args))]
    (Long/parseLong n)
    1))

(defn- publicar-validos!
  [ev catalogo n]
  (dotimes [_ n]
    (let [evento (ifood/evento-simulado catalogo)
          [chave valor] (ifood/chave-e-json evento)
          r (eventos/publicar! ev ifood/topico-pedidos chave valor)]
      (println "publicado pedido" (get-in evento [:order :displayId])
               "total" (str (get-in evento [:order :total :orderAmount]))
               (str "p" (:particao r) "@" (:offset r))))))

(defn -main
  [args]
  (let [cfg (config/carregar)
        db (pg/criar cfg)
        ev (eventos/criar (:kafka cfg))
        catalogo (filterv #(pos? (:estoque %)) (produtos/listar db (lojas/matriz-id db) ""))]
    (try
      (if (empty? catalogo)
        (println "nenhum produto com estoque para sortear")
        (publicar-validos! ev catalogo (quantidade args)))
      (when (some #(= "--invalido" %) args)
        (let [r (eventos/publicar! ev ifood/topico-pedidos "invalido" "{\"eventType\":\"PLACED\",\"order\":{")]
          (println "publicada mensagem malformada" (str "p" (:particao r) "@" (:offset r)))))
      (finally
        (eventos/fechar! ev)
        (pg/fechar! db)))))

(-main *command-line-args*)
