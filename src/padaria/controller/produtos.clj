;; padaria.controller.produtos — ações HTTP do CRUD de produtos (Controller).
;;
;; Cada ação recebe a requisição enriquecida ({:db :usuario :params :query
;; :form ...}), usa o model/repositório e escolhe a view ou o redirecionamento.
(ns padaria.controller.produtos
  (:require [padaria.db.postgres :as pg]
            [padaria.http.response :as resp]
            [padaria.model.produto :as produto]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.estoque :as estoque]
            [padaria.repository.produtos :as repo]
            [padaria.view.produtos :as view]))

(defn id-param
  "O :id da rota como long, ou nil se não for numérico."
  [req]
  (let [s (get-in req [:params :id])]
    (when (re-matches #"\d{1,18}" (str s))
      (Long/parseLong s))))

(defn loja-atual
  "Loja em que a sessão trabalha: a do terminal escolhido, ou a Matriz."
  [req]
  (get-in req [:usuario :loja_atual_id]))

(defn- com-produto
  "Chama (f produto) com o produto do :id da rota (estoque da loja da
  sessão), ou responde 404."
  [req f]
  (if-let [p (some->> (id-param req) (repo/buscar (:db req) (loja-atual req)))]
    (f p)
    (resp/pagina req 404 "nao-encontrado" {} #(view/nao-encontrado (:usuario req)))))

(defn- formulario [req status dados]
  (resp/pagina req status "produto-form" (assoc dados :categorias produto/categorias)
               #(view/formulario (:usuario req) dados)))

(defn index
  "GET /produtos — lista com busca opcional (?q=) e mensagem (?msg=)."
  [req]
  (let [db (:db req)
        termo (get-in req [:query :q] "")
        dados {:produtos (mapv #(assoc % :estoque_baixo (produto/estoque-baixo? %)) (repo/listar db (loja-atual req) termo))
               :termo termo :msg (get-in req [:query :msg]) :resumo (repo/resumo db (loja-atual req))
               :loja (get-in req [:usuario :loja_atual])}]
    (resp/pagina req 200 "produtos" (assoc dados :mensagem (get view/mensagens (:msg dados))) #(view/lista (assoc dados :usuario (:usuario req))))))

(defn- pagina-produto
  [req status p extra]
  (let [msg (get-in req [:query :msg])
        dados (merge {:produto (assoc p :estoque_baixo (produto/estoque-baixo? p))
                      :movimentos (estoque/historico (:db req) (:id p) (loja-atual req) 30)
                      :lojas (estoque/por-loja (:db req) (:id p))
                      :loja (get-in req [:usuario :loja_atual])
                      :tipos_movimento (mapv (fn [[v r]] {:valor v :rotulo r}) produto/tipos-movimento)
                      :campos {} :msg msg :mensagem (get view/mensagens msg)}
                     extra)]
    (resp/pagina req status "produto" dados #(view/detalhe (:usuario req) dados))))

(defn mostrar
  "GET /produtos/:id — dados, histórico do livro de estoque e lançamento."
  [req]
  (com-produto req #(pagina-produto req 200 % {})))

(defn movimentar
  "POST /produtos/:id/estoque (tipo, quantidade, motivo) — lançamento manual."
  [req]
  (com-produto
   req
   (fn [p]
     (let [r (produto/validar-movimento (:form req))
           de-novo #(pagina-produto req 422 p {:erro % :campos (:form req)})]
       (if-let [{:keys [tipo quantidade motivo]} (:movimento r)]
         (try
           (pg/transacao (:db req)
                         (fn [tx]
                           (let [saldo (estoque/movimentar! tx {:produto-id (:id p) :loja-id (loja-atual req)
                                                                :quantidade quantidade :tipo tipo
                                                                :motivo motivo :usuario-id (:id (:usuario req))})]
                             (aud/registrar! tx (:usuario req) (str "estoque." tipo) "produto" (:id p)
                                             (str (:nome p) " · " (get-in req [:usuario :loja_atual]) ": " quantidade
                                                  " (saldo " saldo ") — " motivo)))))
           (resp/redirecionar (str "/produtos/" (:id p) "?msg=movimentado"))
           (catch Exception e
             (if (= :estoque-insuficiente (:kind (ex-data e)))
               (de-novo (str "Não há estoque suficiente: restam " (:saldo (ex-data e)) " unidades."))
               (throw e))))
         (de-novo (:erro r)))))))

(defn novo
  "GET /produtos/novo"
  [req]
  (formulario req 200 {:campos {:estoque "0" :estoque_minimo (str produto/minimo-padrao)} :erros {}}))

(defn criar
  "POST /produtos — valida, insere e redireciona; 422 com erros se inválido."
  [req]
  (let [r (produto/validar (:form req))]
    (if-let [p (:produto r)]
      (do (pg/transacao (:db req)
                        (fn [tx]
                          (let [id (repo/criar! tx (loja-atual req) p (:id (:usuario req)))]
                            (aud/registrar! tx (:usuario req) "produto.criar" "produto" id
                                            (str (:nome p) " por " (:preco p) ", estoque " (:estoque p))))))
        (resp/redirecionar "/produtos?msg=criado"))
      (formulario req 422 r))))

(defn editar
  "GET /produtos/:id/editar"
  [req]
  (com-produto req (fn [p]
                     (formulario req 200 {:id (:id p)
                                          :campos (produto/para-formulario p)
                                          :erros {}}))))

(defn atualizar
  "POST /produtos/:id — valida e atualiza; 422 com erros se inválido."
  [req]
  (com-produto req (fn [p]
                     (let [r (produto/validar (:form req))]
                       (if-let [alterado (:produto r)]
                         (do (pg/transacao (:db req)
                                           (fn [tx]
                                             (repo/atualizar! tx (loja-atual req) (:id p) alterado (:id (:usuario req)))
                                             (aud/registrar! tx (:usuario req) "produto.atualizar" "produto" (:id p)
                                             (str (:nome alterado) " por " (:preco alterado)
                                                  ", estoque " (:estoque p) " -> " (:estoque alterado)))))
                             (resp/redirecionar "/produtos?msg=atualizado"))
                         (formulario req 422 (assoc r :id (:id p))))))))

(defn excluir
  "POST /produtos/:id/excluir (admin)"
  [req]
  (com-produto req (fn [p]
                     (pg/transacao (:db req)
                                   (fn [tx]
                                     (repo/excluir! tx (:id p))
                                     (aud/registrar! tx (:usuario req) "produto.excluir" "produto" (:id p) (:nome p))))
                     (resp/redirecionar "/produtos?msg=excluido"))))
