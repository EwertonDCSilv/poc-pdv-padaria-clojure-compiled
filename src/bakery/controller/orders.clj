;; bakery.controller.orders — pedidos do iFood (HTTP). A mudança de status e
;; a simulação ficam em bakery.services.orders.
(ns bakery.controller.orders
  (:require [bakery.controller.products :refer [id-param]]
            [bakery.http.response :as resp]
            [bakery.model.order :as order]
            [bakery.repository.orders :as repo]
            [bakery.services.orders :as service]))

(defn- with-actions [p]
  (assoc p :actions (order/possible-actions (:status p))))

(defn counts
  "Linhas {:status :n} como mapa status -> quantidade, com zero nos status sem
  registro."
  [statuses lines]
  (merge (zipmap statuses (repeat 0))
         (into {} (map (fn [c] [(:status c) (:n c)]) lines))))

(defn index
  "GET /api/orders?status= — pedidos, filtrados por um status válido."
  [req]
  (let [status (get-in req [:query :status] "")
        status (if (some #(= status %) order/valid-statuses) status "")]
    (resp/ok {:orders (mapv with-actions (repo/list-all (:db req) status))
              :status status
              :statuses order/valid-statuses
              :counts (counts order/valid-statuses (repo/count-by-status (:db req)))})))

(defn- with-order
  [req f]
  (if-let [p (some->> (id-param req) (repo/fetch (:db req)))]
    (f p)
    (resp/not-found)))

(defn show
  "GET /api/orders/:id"
  [req]
  (with-order req #(resp/ok {:order (with-actions %)})))

(defn change-status
  "POST /api/orders/:id/transitions {action, from} — confirm, dispatch,
  deliver ou cancel a partir do status `from` (controle otimista); 409 se a
  ação não vale ou o pedido mudou no meio do caminho."
  [req]
  (with-order
   req
   (fn [p]
     (let [current (get-in req [:input :from] (:status p))]
       (if (service/change-status! (:db req) (:user req) p current (get-in req [:input :action]))
         (resp/ok {:order (with-actions (repo/fetch (:db req) (:id p)))})
         (resp/conflict "conflict" "O pedido mudou de status enquanto você agia; confira e tente de novo."))))))

(defn simulate
  "POST /api/orders/simulations — publica um pedido de teste no tópico
  ifood.orders; o worker o grava em seguida (202)."
  [req]
  (case (service/simulate! (:db req) (:events req))
    :no-products (resp/conflict "no-products" "Cadastre produtos com estoque na Matriz para simular pedidos.")
    :no-kafka (resp/error 503 "no-kafka" "Kafka indisponível: o pedido simulado não foi publicado.")
    (resp/accepted)))
