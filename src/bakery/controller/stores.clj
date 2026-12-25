;; bakery.controller.stores — lojas da rede e terminais (caixas físicos) de
;; cada loja (HTTP). Só administradores.
(ns bakery.controller.stores
  (:require [bakery.controller.products :refer [id-param]]
            [bakery.http.response :as resp]
            [bakery.model.store :as store]
            [bakery.repository.stores :as repo]
            [bakery.services.stores :as service]))

(defn index
  "GET /api/stores — lojas com os terminais e as regiões cadastradas."
  [req]
  (resp/ok {:stores (repo/list-all (:db req)) :regions (repo/regions (:db req))}))

(defn create
  "POST /api/stores {name, cnpj, city, region, address, timezone, opens,
  closes} — 201; 422 com erros de campo, inclusive nome ou CNPJ repetidos."
  [req]
  (let [r (store/validate-store (:input req))]
    (if-let [l (:store r)]
      (let [created (service/create! (:db req) (:user req) l)]
        (if (= :duplicate created)
          (resp/invalid {:name "Já existe uma loja com este nome ou CNPJ."})
          (resp/created {:store (repo/fetch (:db req) (:id created))})))
      (resp/invalid (:errors r)))))

(defn create-terminal
  "POST /api/stores/:id/terminals {name} — 201; 422 com nome inválido ou
  repetido na loja."
  [req]
  (let [l (some->> (id-param req) (repo/fetch (:db req)))
        r (store/validate-terminal (:input req))]
    (cond
      (nil? l) (resp/not-found)
      (:errors r) (resp/invalid {:name "Informe o nome do terminal (até 40 caracteres)."})
      :else (let [created (service/create-terminal! (:db req) (:user req) l (get-in r [:terminal :name]))]
              (if (= :duplicate created)
                (resp/invalid {:name "Esta loja já tem um terminal com esse nome."})
                (resp/created {:terminal (repo/terminal (:db req) (:id created))}))))))

(defn deactivate-terminal
  "DELETE /api/terminals/:id — desativa o terminal; 409 enquanto houver caixa
  aberto nele."
  [req]
  (if-let [id (id-param req)]
    (if (service/deactivate-terminal! (:db req) (:user req) id)
      (resp/no-content)
      (resp/conflict "with-register" "Feche o caixa do terminal antes de desativá-lo."))
    (resp/not-found)))
