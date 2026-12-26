;; bakery.controller.users — administração de usuários (HTTP, admin). Login e
;; logout ficam em bakery.controller.session; as regras, em
;; bakery.services.users.
(ns bakery.controller.users
  (:require [bakery.controller.products :refer [id-param]]
            [bakery.http.response :as resp]
            [bakery.model.user :as user]
            [bakery.repository.users :as repo]
            [bakery.services.users :as service]))

(defn index
  "GET /api/users"
  [req]
  (resp/ok {:users (repo/list-all (:db req))}))

(defn create
  "POST /api/users {name, email, password, role} — 201; 422 com erros de
  campo, inclusive o e-mail duplicado (SQLSTATE 23505)."
  [req]
  (let [r (user/validate (:input req))]
    (if-let [u (:user r)]
      (let [created (service/create! (:db req) (:user req) u)]
        (if (= :duplicate created)
          (resp/invalid {:email "Já existe um usuário com este e-mail."})
          (resp/created {:user (assoc (select-keys u [:name :email :role]) :id (:id created))})))
      (resp/invalid (:errors r)))))

(defn delete
  "DELETE /api/users/:id — 204; 409 ao tentar excluir a si mesmo."
  [req]
  (if-let [id (id-param req)]
    (if (= :own (service/delete! (:db req) (:user req) id))
      (resp/conflict "own" "Você não pode excluir o próprio usuário.")
      (resp/no-content))
    (resp/not-found)))
