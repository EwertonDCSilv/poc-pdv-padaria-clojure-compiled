;; bakery.controller.preorders — agenda de encomendas com retirada marcada
;; (HTTP). Gravação, evento, aviso ao cliente e auditoria ficam em
;; bakery.services.preorders.
(ns bakery.controller.preorders
  (:require [bakery.controller.products :refer [id-param]]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.preorder :as preorder]
            [bakery.repository.preorders :as repo]
            [bakery.services.preorders :as service]
            [bakery.view.preorders :as view]
            [bakery.view.products :as view-products]))

(def messages
  {"created" "Encomenda registrada."
   "status" "Status da encomenda atualizado."
   "conflict" "A encomenda mudou enquanto você agia; confira e tente de novo."})

(def ^:private to-screen service/to-screen)

(defn- with-message
  [data req]
  (let [m (get-in req [:query :msg])]
    (assoc data :msg m :message (get messages m) :alert (= m "conflict"))))

(defn index
  "GET /encomendas?status= — agenda das abertas, ou lista por status."
  [req]
  (let [db (:db req)
        status (get-in req [:query :status] "")
        status (if (some #(= status %) preorder/valid-statuses) status "")
        today (format/today)
        open (mapv to-screen (repo/open db))
        data (with-message {:status status :valid_statuses preorder/valid-statuses
                             :count (repo/count-by-status db) :today today
                             :late (filterv #(neg? (compare (:local_pickup %) (format/local-now))) open)
                             :agenda (preorder/agenda open #(format/day-label today %))
                             :listing (when (seq status) (mapv to-screen (repo/by-status db status)))}
                            req)]
    (resp/page req 200 "preorders" data #(view/agenda (:user req) data))))

(defn- form-page
  [req status data]
  (resp/page req status "preorder-form" data #(view/form-page (:user req) data)))

(defn new
  "GET /preorders/new"
  [req]
  (form-page req 200 {:fields {:date (format/add-days (format/today) 1) :hour "10:00" :deposit ""} :errors {}}))

(defn create
  "POST /preorders"
  [req]
  (let [r (preorder/validate (:form req) (format/local-now))]
    (if-let [e (:preorder r)]
      (let [id (service/create! (:db req) (:user req) e)]
        (resp/redirect (str "/preorders/" id "?msg=created")))
      (form-page req 422 r))))

(defn- with-preorder
  [req f]
  (if-let [e (some->> (id-param req) (repo/fetch (:db req)))]
    (f (to-screen e))
    (resp/page req 404 "not-found" {} #(view-products/not-found (:user req)))))

(defn show
  "GET /preorders/:id"
  [req]
  (with-preorder req (fn [e]
                       (let [data (with-message {:preorder e} req)]
                         (resp/page req 200 "preorder" data #(view/detail (:user req) data))))))

(defn change-status
  "POST /preorders/:id/status (acao, de)"
  [req]
  (with-preorder
   req
   (fn [e]
     (let [current (get-in req [:form :from] (:status e))
           back (str "/preorders/" (:id e) "?msg=")]
       (if (service/change-status! (:db req) (:user req) e current (get-in req [:form :action]))
         (resp/redirect (str back "status"))
         (resp/redirect (str back "conflict")))))))
