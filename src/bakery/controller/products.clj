;; bakery.controller.products — recurso HTTP dos produtos e do livro de
;; estoque (Controller da API JSON).
;;
;; Cada ação recebe a requisição enriquecida ({:db :user :params :query
;; :input ...}), valida com o model, chama bakery.services.products para
;; gravar e responde o recurso ou o erro. O estoque é o da loja da sessão.
(ns bakery.controller.products
  (:require [bakery.http.response :as resp]
            [bakery.model.product :as product]
            [bakery.repository.stock :as stock]
            [bakery.repository.products :as repo]
            [bakery.services.products :as service]))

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

(defn- with-low-stock [p]
  (assoc p :low_stock (product/low-stock? p)))

(defn- fetch [req id]
  (some->> id (repo/fetch (:db req) (current-store req)) with-low-stock))

(defn- with-product
  "Chama (f produto) com o produto do :id da rota (estoque da loja da
  sessão), ou responde 404."
  [req f]
  (if-let [p (fetch req (id-param req))]
    (f p)
    (resp/not-found)))

(defn index
  "GET /api/products?q= — catálogo com o estoque da loja da sessão."
  [req]
  (let [db (:db req)
        term (get-in req [:query :q] "")]
    (resp/ok {:products (mapv with-low-stock (repo/list-all db (current-store req) term))
              :term term
              :summary (repo/summary db (current-store req))
              :store (get-in req [:user :current_store])})))

(defn show
  "GET /api/products/:id — produto, livro de estoque da loja e saldo em cada
  loja da rede."
  [req]
  (with-product req (fn [p]
                      (resp/ok {:product p
                                :movements (stock/history (:db req) (:id p) (current-store req) 30)
                                :stores (stock/by-store (:db req) (:id p))
                                :store (get-in req [:user :current_store])}))))

(defn create
  "POST /api/products {name, category, price, stock, minimum_stock} — 201 com
  o produto; 422 com erros de campo."
  [req]
  (let [r (product/validate (:input req))]
    (if-let [p (:product r)]
      (let [id (service/create! (:db req) (:user req) (store req) p)]
        (resp/created {:product (fetch req id)}))
      (resp/invalid (:errors r)))))

(defn update
  "PUT /api/products/:id — a diferença de estoque vira ajuste no livro."
  [req]
  (with-product req (fn [p]
                      (let [r (product/validate (:input req))]
                        (if-let [changed (:product r)]
                          (do (service/update! (:db req) (:user req) (store req) p changed)
                              (resp/ok {:product (fetch req (:id p))}))
                          (resp/invalid (:errors r)))))))

(defn delete
  "DELETE /api/products/:id (admin)"
  [req]
  (with-product req (fn [p]
                      (service/delete! (:db req) (:user req) p)
                      (resp/no-content))))

(defn move
  "POST /api/products/:id/movements {kind, quantity, reason} — lançamento
  manual no livro da loja; 422 se inválido ou se o saldo ficaria negativo."
  [req]
  (with-product
   req
   (fn [p]
     (let [r (product/validate-movement (:input req))]
       (if-let [m (:movement r)]
         (let [res (service/post! (:db req) (:user req) (store req) p m)]
           (if (contains? res :no-stock)
             (resp/invalid {:quantity (str "Não há estoque suficiente: restam " (:no-stock res) " unidades.")})
             (resp/created {:product (fetch req (:id p)) :balance (:balance res)})))
         (resp/invalid {(:field r) (:error r)}))))))
