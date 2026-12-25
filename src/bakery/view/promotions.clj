;; bakery.view.promotions — promoções do PDV em HTML (sem JavaScript).
(ns bakery.view.promotions
  (:require [bakery.view.components :as c]
            [bakery.view.layout :refer [h page]]))

(defn- line
  [p]
  [(h (:name p)) (h (:rule p)) (h (or (:product p) (:category p) "Venda toda"))
   (cond (not (:active p)) "deactivated" (:effective_now p) "valendo agora" :else "fora do horário ou da vigência")
   (c/form-post (str "/promotions/" (:id p) "/toggle") (c/button (if (:active p) "Desativar" "Ativar") "sec"))])

(defn listing
  "Promoções cadastradas e o formulário de nova promoção."
  [user {:keys [promotions products categories kinds fields errors message]}]
  (page user "Promoções"
          (str (c/notice message)
               (c/header "Promoções" "O PDV aplica sozinho a promoção de maior desconto em cada item.")
               (c/panel "Cadastradas" (c/table ["NOME" "REGRA" "VALE PARA" "SITUAÇÃO" "AÇÕES"]
                                                 (map line promotions) "Nenhuma promoção cadastrada."))
               (c/form-post "/promotions"
                            (str "<h3>Nova promoção</h3>"
                                 (c/field {:name "name" :label "Nome" :value (:name fields) :error (:name errors)
                                           :attrs "maxlength=\"80\" required"})
                                 (c/selection {:name "kind" :label "Tipo" :value (:kind fields) :error (:kind errors)
                                             :options (map (fn [t] [(:value t) (:label t)]) kinds)})
                                 (c/selection {:name "product_id" :label "Produto" :value (str (:product_id fields))
                                             :error (:product_id errors)
                                             :options (cons ["" "—"] (map (fn [p] [(str (:id p)) (:name p)]) products))})
                                 (c/field {:name "buy" :label "Leve (leve X, pague Y)" :value (:buy fields) :error (:buy errors)})
                                 (c/field {:name "pay" :label "Pague" :value (:pay fields) :error (:pay errors)})
                                 (c/selection {:name "category" :label "Categoria (desconto por horário)"
                                             :value (:category fields)
                                             :options (cons ["" "—"] (map (fn [x] [x x]) categories))})
                                 (c/field {:name "percent" :label "Desconto (%)" :value (:percent fields)
                                           :error (:percent errors)})
                                 (c/field {:name "start_hour" :label "Das (hora)" :value (:start_hour fields)
                                           :error (:start_hour errors)})
                                 (c/field {:name "end_hour" :label "Até (hora)" :value (:end_hour fields)
                                           :error (:end_hour errors)})
                                 (c/field {:name "starts_on" :label "Início da vigência" :kind "date" :value (:starts_on fields)
                                           :error (:starts_on errors)})
                                 (c/field {:name "ends_on" :label "Fim da vigência" :kind "date" :value (:ends_on fields)
                                           :error (:ends_on errors)})
                                 "<p>" (c/button "Criar promoção") "</p>")
                            nil "form-card"))))
