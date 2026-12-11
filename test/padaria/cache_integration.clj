;; Testes contra Redis e PostgreSQL reais. Roda como binário nativo, sem
;; callbacks Java. Cada execução usa chaves e tabela próprias e limpa o SQL.
(ns padaria.cache-integration
  (:require [clojure.string :as str]
            [padaria.cache :as cache]
            [padaria.config :as config]
            [padaria.db.migracoes :as migracoes]
            [padaria.db.postgres :as pg]
            [padaria.http.cache :as http-cache]
            [padaria.repository.caixa :as caixas]
            [padaria.teste :refer [verificar concluir]])
  (:import (java.util UUID)
           (java.util.concurrent TimeUnit)))

(defn- sql-valor [db tabela id]
  (:valor (pg/consultar-um db (str "SELECT valor FROM " tabela " WHERE id = ?") [id])))

(defn- testar-redis [cfg]
  (let [a (cache/criar cfg) b (cache/criar cfg)
        n (atom 0)
        calcular #(do (swap! n inc) {:valor "ação" :n 7 :ativo false :vazio nil})
        ler #(cache/buscar! % :compartilhado "1" 1000 calcular (fn [_] true))]
    (try
      (verificar "Redis round-trip preserva dados" (calcular) (ler a))
      (let [antes @n]
        (verificar "segundo cliente compartilha entrada" (ler a) (ler b))
        (verificar "acerto não consulta origem" antes @n))
      (verificar "houve acerto real no segundo cliente" 1 (:acertos @(:contadores b)))
      (let [f #(cache/buscar! a :ttl "1" 30 (fn [] (swap! n inc)) (fn [_] true))
            x (f)]
        (.sleep TimeUnit/MILLISECONDS 60)
        (verificar "Redis expira pelo TTL" (inc x) (f)))
      (cache/buscar! a :nulo "1" 1000 (fn [] nil) (fn [_] true))
      (verificar "nil em cache não é miss" nil
                 (cache/buscar! b :nulo "1" 1000 (fn [] :indevido) (fn [_] true)))
      (finally (cache/fechar! a) (cache/fechar! b)))))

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

(defn- testar-falha [cfg]
  (let [c (cache/criar (assoc cfg :redis-url "redis://127.0.0.1:1/0"))
        n (atom 0)]
    (try
      (verificar "Redis indisponível consulta origem" 1
                 (cache/buscar! c :falha "1" 1000 #(swap! n inc) (fn [_] true)))
      (verificar "falha abre intervalo sem reconectar" false (boolean (cache/ativo? c)))
      (verificar "cálculo com erro propaga uma vez" :erro
                 (try (cache/buscar! c :falha "1" 1000
                                    #(do (swap! n inc) (throw (ex-info "erro da origem" {}))) (fn [_] true))
                      :indevido (catch Exception _ :erro)))
      (verificar "origem não é executada em duplicidade" 2 @n)
      (finally (cache/fechar! c)))))

(defn- testar-banco [cfg]
  (let [a (pg/criar cfg) b (pg/criar cfg)
        tabela (str "cache_teste_" (str/replace (str (UUID/randomUUID)) "-" ""))
        n (atom 0)
        ler #(pg/com-cache b [:teste tabela] 30000
                          (fn [] (swap! n inc) (sql-valor b tabela 1)))]
    (try
      (pg/executar-script! a (str "CREATE TABLE " tabela " (id int PRIMARY KEY, valor text);"
                                  " INSERT INTO " tabela " VALUES (1, 'antes'), (2, 'outro')"))
      (verificar "primeira consulta busca SQL" "antes" (ler))
      (verificar "consulta seguinte reaproveita SQL" "antes" (ler))
      (verificar "SQL executou só uma vez" 1 @n)
      (pg/executar! a (str "UPDATE " tabela " SET valor = 'depois' WHERE id = 1") [])
      (verificar "UPDATE por outra conexão invalida imediatamente" "depois" (ler))
      (try
        (pg/transacao a
                      (fn [tx]
                        (pg/transacao tx #(pg/executar! % (str "UPDATE " tabela " SET valor = 'rollback' WHERE id = 1") []))
                        (verificar "transação lê sua escrita sem cache" "rollback"
                                   (pg/com-cache tx [:teste tabela] 30000 #(sql-valor tx tabela 1)))
                        (throw (ex-info "rollback intencional" {}))))
        (catch Exception _ nil))
      (verificar "transação interna não fez commit antecipado" "depois" (sql-valor b tabela 1))
      (verificar "rollback não contamina cache" "depois" (ler))
      ;; O xid menor continua aberto enquanto o maior faz commit. Um MAX(id)
      ;; não detectaria o commit posterior do menor; o snapshot detecta.
      (pg/transacao a
                    (fn [tx]
                      (pg/executar! tx (str "UPDATE " tabela " SET valor = 'commit-tardio' WHERE id = 1") [])
                      (pg/executar! b (str "UPDATE " tabela " SET valor = 'maior' WHERE id = 2") [])
                      (verificar "escrita não confirmada permanece invisível" "depois" (ler))))
      (verificar "commits fora de ordem invalidam o cache" "commit-tardio" (ler))
      (finally
        (pg/executar-script! a (str "DROP TABLE IF EXISTS " tabela))
        (pg/fechar! a) (pg/fechar! b)))))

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

(let [cfg (assoc (config/carregar) :cache-ativo true
                 :cache-prefixo (str "padaria:teste:" (UUID/randomUUID)))
      db (pg/criar cfg)]
  (try (migracoes/aplicar! db) (finally (pg/fechar! db)))
  (testar-redis cfg)
  (testar-corpo-http cfg)
  (testar-falha cfg)
  (testar-banco cfg)
  (testar-lock cfg)
  (when (pos? (concluir)) (throw (ex-info "Testes Redis/PostgreSQL falharam" {}))))
