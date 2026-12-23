;; bakery.controller.stores — cadastro de lojas da rede e dos terminais (caixas
;; físicos) de cada loja. Só administradores.
(ns bakery.controller.stores
  (:require [bakery.controller.products :refer [id-param]]
            [bakery.util.documents :as documents]
            [bakery.http.response :as resp]
            [bakery.model.store :as store]
            [bakery.repository.stores :as repo]
            [bakery.services.stores :as service]
            [bakery.view.stores :as view]))

(def messages
  {"store" "Loja cadastrada."
   "terminal" "Terminal cadastrado."
   "deactivated" "Terminal desativado."
   "duplicate-terminal" "Esta loja já tem um terminal com esse nome."
   "invalid-terminal" "Informe o nome do terminal (até 40 caracteres)."
   "with-register" "Feche o caixa do terminal antes de desativá-lo."})

(def ^:private alerts #{"duplicate-terminal" "invalid-terminal" "with-register"})

(defn- page
  [req status extra]
  (let [m (get-in req [:query :msg])
        stores (mapv #(assoc % :cnpj_formatted (documents/format-cnpj (:cnpj %))) (repo/list-all (:db req)))
        data (merge {:stores stores :regions (repo/regions (:db req))
                      :timezones (mapv (fn [[v r]] {:value v :label r}) store/timezones)
                      :fields {} :errors {} :msg m :message (get messages m)
                      :alert (contains? alerts m)}
                     extra)]
    (resp/page req status "stores" data #(view/listing (:user req) data))))

(defn index
  "GET /stores (admin)"
  [req]
  (page req 200 {}))

(defn create
  "POST /stores (nome, cnpj, cidade, regiao, endereco, fuso, abre, fecha) —
  nome e CNPJ repetidos viram erro de campo."
  [req]
  (let [r (store/validate-store (:form req))]
    (if-let [l (:store r)]
      (if (= :duplicate (service/create! (:db req) (:user req) l))
        (page req 422 {:fields (:form req) :errors {:name "Já existe uma loja com este nome ou CNPJ."}})
        (resp/redirect "/stores?msg=store"))
      (page req 422 {:fields (:form req) :errors (:errors r)}))))

(defn create-terminal
  "POST /stores/:id/terminals (name)"
  [req]
  (let [l (some->> (id-param req) (repo/fetch (:db req)))
        r (store/validate-terminal (:form req))]
    (cond
      (nil? l) (resp/redirect "/stores")
      (:errors r) (resp/redirect "/stores?msg=invalid-terminal")
      (= :duplicate (service/create-terminal! (:db req) (:user req) l (get-in r [:terminal :name])))
      (resp/redirect "/stores?msg=duplicate-terminal")
      :else (resp/redirect "/stores?msg=terminal"))))

(defn deactivate-terminal
  "POST /terminals/:id/deactivate — recusa enquanto houver caixa aberto."
  [req]
  (if-let [id (id-param req)]
    (if (service/deactivate-terminal! (:db req) (:user req) id)
      (resp/redirect "/stores?msg=deactivated")
      (resp/redirect "/stores?msg=with-register"))
    (resp/redirect "/stores")))
