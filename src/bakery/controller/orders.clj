;; bakery.controller.orders — painel dos pedidos do iFood (HTTP). A mudança
;; de status e a simulação ficam em bakery.services.orders.
(ns bakery.controller.orders
  (:require [bakery.controller.products :refer [id-param]]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.order :as order]
            [bakery.repository.orders :as repo]
            [bakery.services.orders :as service]
            [bakery.view.orders :as view]
            [bakery.view.products :as view-products]))

(defn- to-screen [p]
  (assoc p :received_at_text (format/date-time (:received_at p))
           :actions (order/possible-actions (:status p))))

(defn index
  "GET /orders?status="
  [req]
  (let [status (get-in req [:query :status] "")
        status (if (some #(= status %) order/valid-statuses) status "")
        data {:orders (mapv to-screen (repo/list-all (:db req) status))
               :status status :valid_statuses order/valid-statuses
               :count (repo/count-by-status (:db req))
               :msg (get-in req [:query :msg])}]
    (resp/page req 200 "orders" (assoc data :message (get view/messages (:msg data))) #(view/listing (assoc data :user (:user req))))))

(defn- with-order
  [req f]
  (if-let [p (some->> (id-param req) (repo/fetch (:db req)))]
    (f p)
    (resp/page req 404 "not-found" {} #(view-products/not-found (:user req)))))

(defn show
  "GET /orders/:id"
  [req]
  (with-order req (fn [p]
                   (let [data {:order (to-screen p) :msg (get-in req [:query :msg])}]
                     (resp/page req 200 "order" (assoc data :message (get view/messages (:msg data))) #(view/detail (assoc data :user (:user req))))))))

(defn change-status
  "POST /orders/:id/status (action=confirm|dispatch|deliver|cancel)."
  [req]
  (with-order
   req
   (fn [p]
     (let [current (get-in req [:form :from] (:status p))
           back (str "/orders/" (:id p) "?msg=")]
       (if (service/change-status! (:db req) (:user req) p current (get-in req [:form :action]))
         (resp/redirect (str back "status"))
         (resp/redirect (str back "conflict")))))))

(defn simulate
  "POST /orders/simulate — publica um pedido de teste no tópico ifood.orders."
  [req]
  (case (service/simulate! (:db req) (:events req))
    :no-products (resp/redirect "/orders")
    :no-kafka (resp/redirect "/orders?msg=no-kafka")
    (resp/redirect "/orders?msg=simulated")))
