;; bakery.controller.promotions — cadastro das promoções que o PDV aplica
;; sozinho (leve X pague Y e desconto por horário). Só administradores.
(ns bakery.controller.promotions
  (:require [bakery.controller.products :refer [id-param current-store]]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.promotion :as promotion]
            [bakery.repository.products :as products]
            [bakery.repository.promotions :as repo]
            [bakery.services.promotions :as service]
            [bakery.view.promotions :as view]))

(def messages
  {"created" "Promoção criada. O PDV já aplica a regra."
   "activated" "Promoção ativada."
   "deactivated" "Promoção desativada."})

(defn- page
  [req status extra]
  (let [db (:db req)
        today (format/today)
        hour (format/local-hour)
        listing (mapv #(assoc % :rule (promotion/describe %) :effective_now (promotion/effective? % today hour))
                    (repo/list-all db))
        prods (products/list-all db (current-store req) "")
        m (get-in req [:query :msg])
        data (merge {:promotions listing
                      :products (mapv #(select-keys % [:id :name :category]) prods)
                      :categories (vec (distinct (map :category prods)))
                      :kinds (mapv (fn [[v r]] {:value v :label r}) promotion/kinds)
                      :fields {:kind "buy_x_pay_y"} :errors {} :msg m :message (get messages m)}
                     extra)]
    (resp/page req status "promotions" data #(view/listing (:user req) data))))

(defn index
  "GET /promotions (admin)"
  [req]
  (page req 200 {}))

(defn create
  "POST /promotions (admin)"
  [req]
  (let [r (promotion/validate (:form req))]
    (if-let [p (:promotion r)]
      (do (service/create! (:db req) (:user req) p)
          (resp/redirect "/promotions?msg=created"))
      (page req 422 {:fields (:form req) :errors (:errors r)}))))

(defn toggle
  "POST /promotions/:id/toggle (admin) — ativa ou desativa."
  [req]
  (let [id (id-param req)
        active (when id (service/toggle! (:db req) (:user req) id))]
    (if (nil? active)
      (resp/redirect "/promotions")
      (resp/redirect (str "/promotions?msg=" (if active "activated" "deactivated"))))))
