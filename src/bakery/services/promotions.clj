;; bakery.services.promotions — cadastro das promoções que o PDV aplica sozinho
;; (leve X pague Y e desconto por horário), com auditoria.
(ns bakery.services.promotions
  (:require [bakery.model.promotion :as promotion]
            [bakery.repository.audit :as audit]
            [bakery.repository.promotions :as repo]))

(defn create!
  "Cadastra a promoção `p` (validada). Devolve o id."
  [db user p]
  (let [id (repo/create! db (:id user) p)]
    (audit/record! db user "promotion.create" "promotion" id (str (:name p) " — " (promotion/describe p)))
    id))

(defn toggle!
  "Ativa ou desativa a promoção `id`. Devolve true se ficou ativa, false se
  ficou inativa, nil se não existe."
  [db user id]
  (let [active (repo/toggle! db id)]
    (when-not (nil? active)
      (audit/record! db user (if active "promotion.activate" "promotion.deactivate") "promotion" id nil))
    active))
