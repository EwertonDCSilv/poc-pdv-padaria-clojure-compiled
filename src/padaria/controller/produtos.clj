;; padaria.controller.produtos — ações HTTP do CRUD de produtos (Controller).
;;
;; Cada ação recebe a requisição enriquecida ({:db :usuario :params :query
;; :form ...}), usa o model/repositório e escolhe a view ou o redirecionamento.
(ns padaria.controller.produtos
  (:require [padaria.http.response :as resp]
            [padaria.model.produto :as produto]
            [padaria.repository.produtos :as repo]
            [padaria.view.produtos :as view]))

(defn id-param
  "O :id da rota como long, ou nil se não for numérico."
  [req]
  (let [s (get-in req [:params :id])]
    (when (re-matches #"\d{1,18}" (str s))
      (Long/parseLong s))))

(defn- com-produto
  "Chama (f produto) com o produto do :id da rota, ou responde 404."
  [req f]
  (if-let [p (some->> (id-param req) (repo/buscar (:db req)))]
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
        dados {:produtos (mapv #(assoc % :estoque_baixo (produto/estoque-baixo? %)) (repo/listar db termo))
               :termo termo :msg (get-in req [:query :msg]) :resumo (repo/resumo db)}]
    (resp/pagina req 200 "produtos" (assoc dados :mensagem (get view/mensagens (:msg dados))) #(view/lista (assoc dados :usuario (:usuario req))))))

(defn mostrar
  "GET /produtos/:id"
  [req]
  (com-produto req (fn [p]
                     (resp/pagina req 200 "produto" {:produto (assoc p :estoque_baixo (produto/estoque-baixo? p))}
                                  #(view/detalhe (:usuario req) p)))))

(defn novo
  "GET /produtos/novo"
  [req]
  (formulario req 200 {:campos {:estoque "0"} :erros {}}))

(defn criar
  "POST /produtos — valida, insere e redireciona; 422 com erros se inválido."
  [req]
  (let [r (produto/validar (:form req))]
    (if-let [p (:produto r)]
      (do (repo/criar! (:db req) p)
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
                         (do (repo/atualizar! (:db req) (:id p) alterado)
                             (resp/redirecionar "/produtos?msg=atualizado"))
                         (formulario req 422 (assoc r :id (:id p))))))))

(defn excluir
  "POST /produtos/:id/excluir (admin)"
  [req]
  (com-produto req (fn [p]
                     (repo/excluir! (:db req) (:id p))
                     (resp/redirecionar "/produtos?msg=excluido"))))
