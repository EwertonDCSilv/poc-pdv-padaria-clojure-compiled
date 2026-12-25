;; bakery.controller.products — ações HTTP do CRUD de produtos (Controller).
;;
;; Cada ação recebe a requisição enriquecida ({:db :user :params :query
;; :form ...}), valida com o model, chama bakery.services.products para
;; gravar e escolhe a view ou o redirecionamento.
(ns bakery.controller.products
  (:require [bakery.http.response :as resp]
            [bakery.model.product :as product]
            [bakery.repository.stock :as stock]
            [bakery.repository.products :as repo]
            [bakery.services.products :as service]
            [bakery.view.products :as view]))

(defn id-param
  "O :id da rota como long, ou nil se não for numérico."
  [req]
  (let [s (get-in req [:params :id])]
    (when (re-matches #"\d{1,18}" (str s))
      (Long/parseLong s))))

(defn current-store
  "Loja em que a sessão trabalha: a do terminal escolhido, ou a Matriz."
  [req]
  (get-in req [:user :current_store_id]))

(defn- store [req]
  {:id (current-store req) :name (get-in req [:user :current_store])})

(defn- with-product
  "Chama (f produto) com o produto do :id da rota (estoque da loja da
  sessão), ou responde 404."
  [req f]
  (if-let [p (some->> (id-param req) (repo/fetch (:db req) (current-store req)))]
    (f p)
    (resp/page req 404 "not-found" {} #(view/not-found (:user req)))))

(defn- form-page [req status data]
  (resp/page req status "product-form" (assoc data :categories product/categories)
               #(view/form-page (:user req) data)))

(defn index
  "GET /products — lista com busca opcional (?q=) e mensagem (?msg=)."
  [req]
  (let [db (:db req)
        term (get-in req [:query :q] "")
        data {:products (mapv #(assoc % :low_stock (product/low-stock? %)) (repo/list-all db (current-store req) term))
               :term term :msg (get-in req [:query :msg]) :summary (repo/summary db (current-store req))
               :store (get-in req [:user :current_store])}]
    (resp/page req 200 "products" (assoc data :message (get view/messages (:msg data))) #(view/listing (assoc data :user (:user req))))))

(defn- product-page
  [req status p extra]
  (let [msg (get-in req [:query :msg])
        data (merge {:product (assoc p :low_stock (product/low-stock? p))
                      :movements (stock/history (:db req) (:id p) (current-store req) 30)
                      :stores (stock/by-store (:db req) (:id p))
                      :store (get-in req [:user :current_store])
                      :movement_kinds (mapv (fn [[v r]] {:value v :label r}) product/movement-kinds)
                      :fields {} :msg msg :message (get view/messages msg)}
                     extra)]
    (resp/page req status "product" data #(view/detail (:user req) data))))

(defn show
  "GET /products/:id — dados, histórico do livro de estoque e lançamento."
  [req]
  (with-product req #(product-page req 200 % {})))

(defn move
  "POST /products/:id/stock (tipo, quantidade, motivo) — lançamento manual."
  [req]
  (with-product
   req
   (fn [p]
     (let [r (product/validate-movement (:form req))
           again #(product-page req 422 p {:error % :fields (:form req)})]
       (if-let [m (:movement r)]
         (let [res (service/post! (:db req) (:user req) (store req) p m)]
           (if (contains? res :no-stock)
             (again (str "Não há estoque suficiente: restam " (:no-stock res) " unidades."))
             (resp/redirect (str "/products/" (:id p) "?msg=moved"))))
         (again (:error r)))))))

(defn new
  "GET /products/new"
  [req]
  (form-page req 200 {:fields {:stock "0" :minimum_stock (str product/default-minimum)} :errors {}}))

(defn create
  "POST /products — valida, insere e redireciona; 422 com erros se inválido."
  [req]
  (let [r (product/validate (:form req))]
    (if-let [p (:product r)]
      (do (service/create! (:db req) (:user req) (store req) p)
          (resp/redirect "/products?msg=created"))
      (form-page req 422 r))))

(defn edit
  "GET /products/:id/edit"
  [req]
  (with-product req (fn [p]
                     (form-page req 200 {:id (:id p)
                                          :fields (product/to-form p)
                                          :errors {}}))))

(defn update
  "POST /products/:id — valida e atualiza; 422 com erros se inválido."
  [req]
  (with-product req (fn [p]
                     (let [r (product/validate (:form req))]
                       (if-let [changed (:product r)]
                         (do (service/update! (:db req) (:user req) (store req) p changed)
                             (resp/redirect "/products?msg=updated"))
                         (form-page req 422 (assoc r :id (:id p))))))))

(defn delete
  "POST /products/:id/delete (admin)"
  [req]
  (with-product req (fn [p]
                     (service/delete! (:db req) (:user req) p)
                     (resp/redirect "/products?msg=deleted"))))
