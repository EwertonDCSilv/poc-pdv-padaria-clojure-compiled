;; bakery.controller.promotions — promoções que o PDV aplica sozinho (leve X
;; pague Y e desconto por horário). Só administradores.
(ns bakery.controller.promotions
  (:require [bakery.controller.products :refer [id-param current-store]]
            [bakery.util.format :as format]
            [bakery.http.response :as resp]
            [bakery.model.promotion :as promotion]
            [bakery.repository.products :as products]
            [bakery.repository.promotions :as repo]
            [bakery.services.promotions :as service]))

(defn- with-effective
  "Promoção com :effective_now (vale neste dia e hora)."
  [p today hour]
  (assoc p :effective_now (promotion/effective? p today hour)))

(defn index
  "GET /api/promotions — promoções e o catálogo para escolher produto ou
  categoria."
  [req]
  (let [db (:db req)
        today (format/today)
        hour (format/local-hour)
        prods (products/list-all db (current-store req) "")]
    (resp/ok {:promotions (mapv #(with-effective % today hour) (repo/list-all db))
              :products (mapv #(select-keys % [:id :name :category]) prods)
              :categories (vec (distinct (map :category prods)))})))

(defn create
  "POST /api/promotions — 201; 422 com erros de campo."
  [req]
  (let [r (promotion/validate (:input req))]
    (if-let [p (:promotion r)]
      (let [id (service/create! (:db req) (:user req) p)]
        (resp/created {:promotion (with-effective (repo/fetch (:db req) id) (format/today) (format/local-hour))}))
      (resp/invalid (:errors r)))))

(defn activate
  "PUT /api/promotions/:id/active {active: true|false} — ativa ou desativa."
  [req]
  (let [id (id-param req)
        p (when id (repo/fetch (:db req) id))
        wanted (get-in req [:input :active])]
    (cond
      (nil? p) (resp/not-found)
      (not (contains? #{"true" "false"} wanted)) (resp/invalid {:active "Informe true ou false."})
      :else (do (when-not (= (= "true" wanted) (:active p))
                  (service/toggle! (:db req) (:user req) id))
                (resp/ok {:promotion (with-effective (repo/fetch (:db req) id) (format/today) (format/local-hour))})))))
