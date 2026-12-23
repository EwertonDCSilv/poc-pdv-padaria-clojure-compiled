;; padaria.repository.produtos-test — e2e de padaria.repository.produtos:
;; seleção de produtos da venda com JDBC real e dados temporários (tabelas
;; TEMP que somem no commit), pela mesma validação do PDV. Não altera os
;; produtos persistentes do banco de execução.
(ns padaria.repository.produtos-test
  (:require [padaria.db.postgres :as pg]
            [padaria.http.request :as request]
            [padaria.model.venda :as venda]
            [padaria.repository.produtos :as produtos]
            [padaria.teste :refer [verificar]]))

(defn testar
  "Executa os testes e2e de padaria.repository.produtos com a configuração `cfg`."
  [cfg]
  (verificar "seleção vazia não precisa abrir conexão" [] (produtos/buscar-ids nil 1 []))
  (let [db (pg/criar cfg)]
    (try
      (pg/transacao
       db
       (fn [tx]
         (pg/executar-script!
          tx
          (str "CREATE TEMP TABLE produtos (id bigint PRIMARY KEY, nome text, categoria text,"
               " preco numeric(10,2), estoque_minimo integer) ON COMMIT DROP;"
               " CREATE TEMP TABLE estoque_lojas (loja_id bigint, produto_id bigint, estoque integer,"
               " PRIMARY KEY (loja_id, produto_id)) ON COMMIT DROP;"
               " INSERT INTO produtos SELECT g, 'Produto ' || g, 'Doces', 2.50, 10"
               " FROM generate_series(1,5000) g;"
               " INSERT INTO estoque_lojas SELECT l, g, CASE WHEN l = 1 THEN 100 ELSE 7 END"
               " FROM generate_series(1,5000) g CROSS JOIN generate_series(1,2) l"))
         (verificar "IDs repetidos e ausentes não duplicam linhas" [1 2]
                    (mapv :id (produtos/buscar-ids tx 1 [2 1 2 999999])))
         (verificar "seleção preserva dados e preço decimal do banco"
                    {:id 1 :nome "Produto 1" :categoria "Doces" :preco "2.50" :estoque 100 :estoque_minimo 10}
                    (first (produtos/buscar-ids tx 1 [1])))
         (verificar "estoque é o da loja pedida" [100 7]
                    (mapv #(:estoque (first (produtos/buscar-ids tx % [1]))) [1 2]))
         (verificar "catálogo grande devolve só o produto pedido" [4999]
                    (mapv :id (produtos/buscar-ids tx 1 [4999])))
         (let [ids (vec (range 1 1003))]
           (verificar "seleção atravessa lotes mantendo ordem e unicidade" ids
                      (mapv :id (produtos/buscar-ids tx 1 (concat [1002 1 999999] ids)))))
         (pg/executar! tx "UPDATE produtos SET preco = 3.75, nome = 'Preço atual' WHERE id = ?" [1])
         (verificar "lê escrita da própria transação sem cache" ["3.75" "Preço atual"]
                    ((juxt :preco :nome) (first (produtos/buscar-ids tx 1 [1]))))
         (let [catalogo (into {} (map (juxt :id identity) (produtos/buscar-ids tx 1 [1 2])))
               contexto {:dia "2026-12-11" :hora 12
                         :promocoes [{:nome "Doces 10%" :tipo "horario" :categoria "Doces"
                                      :percentual "10.00" :hora_inicio 0 :hora_fim 24}]}]
           (doseq [texto ["forma=debito"
                          "q_1=0&q_2=x&forma=pix"
                          "q_1=-1&q_2=1.5&forma=pix"
                          "q_1=1000&forma=debito"
                          "q_999999=1&forma=debito"
                          "q_1=1&q_999999=2&forma=debito"
                          "q_1=2&q_2=3&forma=dinheiro&recebido=30&desconto=10%25&cpf=52998224725"
                          "q_1=1&q_1=3&forma=pix"
                          "q_01=2&q_1=3&forma=credito"
                          "q_1=1&q_2=0&q_invalido=1&forma=debito"]]
             (let [form (request/parse-params texto)
                   parcial (into {} (map (juxt :id identity)
                                        (produtos/buscar-ids tx 1 (keys (venda/quantidades form)))))]
               (verificar (str "seleção mantém validação: " texto)
                          (venda/montar form catalogo contexto)
                          (venda/montar form parcial contexto)))))))
      (finally (pg/fechar! db)))))
