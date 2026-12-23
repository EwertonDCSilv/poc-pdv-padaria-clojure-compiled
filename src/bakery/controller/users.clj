;; bakery.controller.users — login/logout e administração de usuários
;; (HTTP: cookie, IP do proxy e telas). As regras ficam em
;; bakery.services.users.
(ns bakery.controller.users
  (:require [clojure.string :as str]
            [bakery.controller.products :refer [id-param]]
            [bakery.http.response :as resp]
            [bakery.model.user :as user]
            [bakery.repository.users :as repo]
            [bakery.services.users :as service]
            [bakery.view.users :as view]))

(def session-cookie "bakery_session")
(def ^:private session-duration (* 8 60 60))

(defn- login-page [req status data]
  (resp/page req status "login" data #(view/login data)))

(defn- form-page [req status data]
  (resp/page req status "user-form" (assoc data :roles (user/role-options))
               #(view/form-page (assoc data :user (:user req)))))

(defn- safe-destination
  "Só aceita caminhos locais (\"/...\" e não \"//...\") para evitar open redirect."
  [next]
  (if (and (str/starts-with? (str next) "/") (not (str/starts-with? (str next) "//")))
    next
    "/dashboard"))

(defn login-form
  "GET /login"
  [req]
  (login-page req 200 {:next (get-in req [:query :next] "/dashboard")}))

(defn client-ip
  "IP do cliente informado pelo proxy confiável (X-Real-IP), ou nil. Sem
  BAKERY_TRUST_PROXY o header é ignorado; valores que não parecem IPv4 ou
  IPv6 também."
  [req]
  (when (get-in req [:config :trust-proxy])
    (let [ip (str/trim (str (get-in req [:headers :x-real-ip])))]
      (when (and (<= 2 (count ip) 45) (re-matches #"[0-9A-Fa-f:.]+" ip))
        ip))))

(defn- locked
  "POST /login com o e-mail ou o IP bloqueado: 429 sem conferir a senha."
  [req email next reason]
  (login-page req 429 {:email email :next next
                         :error (str (if (= reason :ip)
                                      "Muitas tentativas a partir deste endereço. Aguarde "
                                      "Muitas tentativas para este e-mail. Aguarde ")
                                    repo/lockout-minutes " minutos e tente de novo.")}))

(defn login
  "POST /login — abre a sessão por cookie; 429 quando o e-mail ou o IP está
  bloqueado (bakery.services.users/login!), 401 com senha errada."
  [req]
  (let [{:keys [password next]} (:form req)
        email (str/trim (str (get-in req [:form :email])))
        r (service/login! (:db req) email (str password) (client-ip req))]
    (cond
      (:token r) (resp/with-cookie (resp/redirect (safe-destination next))
                                  session-cookie (:token r) session-duration)
      (:locked r) (locked req email next (:locked r))
      :else (login-page req 401 {:email email :next next :error "E-mail ou senha inválidos."}))))

(defn logout
  "POST /logout"
  [req]
  (service/logout! (:db req) (:user req) (get-in req [:cookies session-cookie]))
  (resp/delete-cookie (resp/redirect "/login") session-cookie))

(defn index
  "GET /users (admin)"
  [req]
  (let [data {:users (repo/list-all (:db req)) :msg (get-in req [:query :msg])}]
    (resp/page req 200 "users" (assoc data :message (get view/messages (:msg data))) #(view/listing (assoc data :user (:user req))))))

(defn new
  "GET /users/new (admin)"
  [req]
  (form-page req 200 {:fields {:role "clerk"} :errors {}}))

(defn create
  "POST /users (admin) — e-mail duplicado vira erro de campo (SQLSTATE 23505)."
  [req]
  (let [r (user/validate (:form req))
        form-error (fn [errors fields]
                    (form-page req 422 {:fields (dissoc fields :password) :errors errors}))]
    (if-let [u (:user r)]
      (if (= :duplicate (service/create! (:db req) (:user req) u))
        (form-error {:email "Já existe um usuário com este e-mail."} (dissoc u :password))
        (resp/redirect "/users?msg=created"))
      (form-error (:errors r) (:fields r)))))

(defn delete
  "POST /users/:id/delete (admin) — não permite excluir a si mesmo."
  [req]
  (let [id (id-param req)]
    (cond
      (nil? id) (resp/redirect "/users")
      (= :own (service/delete! (:db req) (:user req) id)) (resp/redirect "/users?msg=own")
      :else (resp/redirect "/users?msg=deleted"))))
