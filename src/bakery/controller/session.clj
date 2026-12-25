;; bakery.controller.session — sessão por cookie: entrar, sair, quem está
;; logado e o terminal do PDV escolhido na sessão (HTTP). As regras ficam em
;; bakery.services.users.
(ns bakery.controller.session
  (:require [clojure.string :as str]
            [bakery.http.response :as resp]
            [bakery.repository.stores :as stores]
            [bakery.repository.users :as repo]
            [bakery.services.users :as service]
            [bakery.util.security :as security]))

(def session-cookie "bakery_session")
(def ^:private session-duration (* 8 60 60))

(defn token
  "Token de sessão do cookie, ou nil."
  [req]
  (get-in req [:cookies session-cookie]))

(defn public-user
  "Usuário da sessão como a API o expõe: sem hash de senha."
  [u]
  (select-keys u [:id :name :email :role :terminal_id :terminal :store_id :store
                  :current_store_id :current_store]))

(defn- session-body
  [u session-token]
  {:user (public-user u) :csrf_token (security/csrf session-token)})

(defn client-ip
  "IP do cliente informado pelo proxy confiável (X-Real-IP), ou nil. Sem
  BAKERY_TRUST_PROXY o header é ignorado; valores que não parecem IPv4 ou
  IPv6 também."
  [req]
  (when (get-in req [:config :trust-proxy])
    (let [ip (str/trim (str (get-in req [:headers :x-real-ip])))]
      (when (and (<= 2 (count ip) 45) (re-matches #"[0-9A-Fa-f:.]+" ip))
        ip))))

(defn show
  "GET /api/session — usuário logado e token anti-CSRF; 401 sem sessão."
  [req]
  (if-let [u (:user req)]
    (resp/ok (session-body u (token req)))
    (resp/error 401 "unauthenticated" "Entre com seu e-mail e senha.")))

(defn create
  "POST /api/session {email, password} — abre a sessão por cookie; 401 com
  senha errada, 429 quando o e-mail ou o IP está bloqueado."
  [req]
  (let [email (str/trim (str (get-in req [:input :email])))
        r (service/login! (:db req) email (str (get-in req [:input :password])) (client-ip req))]
    (cond
      (:token r) (resp/with-cookie (resp/ok (session-body (repo/session-user (:db req) (:token r)) (:token r)))
                                  session-cookie (:token r) session-duration)
      (:locked r) (resp/error 429 "locked"
                              (str (if (= :ip (:locked r))
                                     "Muitas tentativas a partir deste endereço. Aguarde "
                                     "Muitas tentativas para este e-mail. Aguarde ")
                                   repo/lockout-minutes " minutos e tente de novo."))
      :else (resp/error 401 "invalid-credentials" "E-mail ou senha inválidos."))))

(defn destroy
  "DELETE /api/session — encerra a sessão e apaga o cookie."
  [req]
  (service/logout! (:db req) (:user req) (token req))
  (resp/delete-cookie (resp/no-content) session-cookie))

(defn choose-terminal
  "PUT /api/session/terminal {terminal_id} — grava o terminal do PDV na
  sessão; 422 se não for um terminal ativo."
  [req]
  (let [id (some->> (get-in req [:input :terminal_id]) str (re-matches #"\d{1,18}") Long/parseLong)
        t (when id (stores/terminal (:db req) id))]
    (if (and t (:active t))
      (do (repo/choose-terminal! (:db req) (token req) (:id t))
          (resp/ok (session-body (repo/session-user (:db req) (token req)) (token req))))
      (resp/invalid {:terminal_id "Escolha um terminal ativo."}))))
