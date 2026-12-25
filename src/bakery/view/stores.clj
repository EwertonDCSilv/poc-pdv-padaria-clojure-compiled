;; bakery.view.stores — lojas e terminais em HTML (sem JavaScript).
(ns bakery.view.stores
  (:require [clojure.string :as str]
            [bakery.view.components :as c]
            [bakery.view.layout :refer [h page]]))

(defn- terminal-html
  [t]
  [(h (:name t))
   (cond (not (:active t)) "deactivated" (:register_open t) "caixa aberto" :else "free")
   (if (:active t)
     (c/form-post (str "/terminals/" (:id t) "/deactivate") (c/button "Desativar" "danger")
                  "Desativar este terminal?")
     "")])

(defn- hours
  [l]
  (when (or (:opens l) (:closes l))
    (str (or (:opens l) "?") "–" (or (:closes l) "?"))))

(defn- store-html
  [l]
  (c/panel (str (:name l) " · " (:city l) (if (:cnpj l) (str " · CNPJ " (:cnpj_formatted l)) ""))
            (str "<p>" (h (str/join " · " (remove nil? [(str "Região " (:region l)) (:address l) (hours l) (:timezone l)])))
                 "</p>"
                 (c/table ["TERMINAL" "SITUAÇÃO" "AÇÕES"] (map terminal-html (:terminals l)) "Nenhum terminal.")
                 (c/form-post (str "/stores/" (:id l) "/terminals")
                              (str "<label for=\"terminal-" (:id l) "\">Novo terminal</label>"
                                   "<input id=\"terminal-" (:id l) "\" name=\"name\" maxlength=\"40\" required>"
                                   "<p>" (c/button "Adicionar terminal" "sec") "</p>")))))

(defn listing
  "Lojas com seus terminais e o formulário de nova loja."
  [user {:keys [stores regions timezones fields errors message alert]}]
  (page user "Lojas"
          (str (c/notice message alert)
               (c/header "Lojas e terminais" "Cada terminal é um caixa físico, com o próprio caixa aberto.")
               (str/join "" (map store-html stores))
               (c/form-post "/stores"
                            (str "<h3>Nova loja</h3>"
                                 (c/field {:name "name" :label "Nome" :value (:name fields) :error (:name errors)
                                           :attrs "maxlength=\"80\" required"})
                                 (c/field {:name "cnpj" :label "CNPJ (opcional)" :value (:cnpj fields) :error (:cnpj errors)
                                           :attrs "inputmode=\"numeric\""})
                                 (c/field {:name "city" :label "Cidade" :value (:city fields) :error (:city errors)})
                                 (c/field {:name "region" :label "Região" :value (:region fields) :error (:region errors)
                                           :attrs (str "maxlength=\"60\" list=\"regions\" placeholder=\"Sem região\"")})
                                 "<datalist id=\"regions\">"
                                 (str/join "" (map #(str "<option value=\"" (h %) "\">") regions))
                                 "</datalist>"
                                 (c/field {:name "address" :label "Endereço (opcional)" :value (:address fields)
                                           :error (:address errors) :attrs "maxlength=\"160\""})
                                 (c/selection {:name "timezone" :label "Fuso horário" :value (or (:timezone fields) "America/Sao_Paulo")
                                             :error (:timezone errors) :options (map (juxt :value :label) timezones)})
                                 (c/field {:name "opens" :label "Abre às (opcional)" :value (:opens fields) :error (:opens errors)
                                           :kind "time"})
                                 (c/field {:name "closes" :label "Fecha às (opcional)" :value (:closes fields) :error (:closes errors)
                                           :kind "time"})
                                 "<p>" (c/button "Cadastrar loja") "</p>")
                            nil "form-card"))))
