;; bakery.controller.preorders — encomendas com retirada marcada (HTTP).
;; Gravação, evento, aviso ao cliente e auditoria ficam em
;; bakery.services.preorders.
(ns bakery.controller.preorders
  (:require [bakery.controller.orders :refer [counts]]
            [bakery.controller.products :refer [id-param]]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.preorder :as preorder]
            [bakery.repository.preorders :as repo]
            [bakery.services.preorders :as service]))

(defn- with-actions
  [e]
  (assoc e :actions (preorder/possible-actions (:status e))))

(defn index
  "GET /api/preorders?status= — agenda das abertas, agrupada por dia, ou a
  lista de um status."
  [req]
  (let [db (:db req)
        status (get-in req [:query :status] "")
        status (if (some #(= status %) preorder/valid-statuses) status "")
        open (mapv with-actions (repo/open db))
        now (format/local-now)]
    (resp/ok {:status status
              :statuses preorder/valid-statuses
              :counts (counts preorder/valid-statuses (repo/count-by-status db))
              :today (format/today)
              :late (mapv :id (filter #(neg? (compare (:local_pickup %) now)) open))
              :agenda (mapv #(dissoc % :label) (preorder/agenda open (constantly nil)))
              :listing (if (seq status) (mapv with-actions (repo/by-status db status)) [])})))

(defn create
  "POST /api/preorders {customer, phone, email, description, value, deposit,
  date, hour, note} — 201; 422 com erros de campo."
  [req]
  (let [r (preorder/validate (:input req) (format/local-now))]
    (if-let [e (:preorder r)]
      (let [id (service/create! (:db req) (:user req) e)]
        (resp/created {:preorder (with-actions (repo/fetch (:db req) id))}))
      (resp/invalid (:errors r)))))

(defn- with-preorder
  [req f]
  (if-let [e (some->> (id-param req) (repo/fetch (:db req)))]
    (f e)
    (resp/not-found)))

(defn show
  "GET /api/preorders/:id"
  [req]
  (with-preorder req #(resp/ok {:preorder (with-actions %)})))

(defn change-status
  "POST /api/preorders/:id/transitions {action, from} — produce, ready,
  deliver ou cancel; 409 se a ação não vale ou a encomenda mudou."
  [req]
  (with-preorder
   req
   (fn [e]
     (let [current (get-in req [:input :from] (:status e))]
       (if (service/change-status! (:db req) (:user req) (service/to-screen e) current (get-in req [:input :action]))
         (resp/ok {:preorder (with-actions (repo/fetch (:db req) (:id e)))})
         (resp/conflict "conflict" "A encomenda mudou enquanto você agia; confira e tente de novo."))))))
