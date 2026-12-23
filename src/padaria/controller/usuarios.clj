;; padaria.controller.usuarios — login/logout e administração de usuários
;; (HTTP: cookie, IP do proxy e telas). As regras ficam em
;; padaria.services.usuarios.
(ns padaria.controller.usuarios
  (:require [clojure.string :as str]
            [padaria.controller.produtos :refer [id-param]]
            [padaria.http.response :as resp]
            [padaria.model.usuario :as usuario]
            [padaria.repository.usuarios :as repo]
            [padaria.services.usuarios :as servico]
            [padaria.view.usuarios :as view]))

(def cookie-sessao "padaria_sessao")
(def ^:private duracao-sessao (* 8 60 60))

(defn- pagina-login [req status dados]
  (resp/pagina req status "login" dados #(view/login dados)))

(defn- formulario [req status dados]
  (resp/pagina req status "usuario-form" (assoc dados :papeis usuario/papeis)
               #(view/formulario (assoc dados :usuario (:usuario req)))))

(defn- destino-seguro
  "Só aceita caminhos locais (\"/...\" e não \"//...\") para evitar open redirect."
  [proximo]
  (if (and (str/starts-with? (str proximo) "/") (not (str/starts-with? (str proximo) "//")))
    proximo
    "/painel"))

(defn login-form
  "GET /login"
  [req]
  (pagina-login req 200 {:proximo (get-in req [:query :proximo] "/painel")}))

(defn ip-cliente
  "IP do cliente informado pelo proxy confiável (X-Real-IP), ou nil. Sem
  PADARIA_CONFIAR_PROXY o header é ignorado; valores que não parecem IPv4 ou
  IPv6 também."
  [req]
  (when (get-in req [:config :confiar-proxy])
    (let [ip (str/trim (str (get-in req [:headers :x-real-ip])))]
      (when (and (<= 2 (count ip) 45) (re-matches #"[0-9A-Fa-f:.]+" ip))
        ip))))

(defn- bloqueado
  "POST /login com o e-mail ou o IP bloqueado: 429 sem conferir a senha."
  [req email proximo motivo]
  (pagina-login req 429 {:email email :proximo proximo
                         :erro (str (if (= motivo :ip)
                                      "Muitas tentativas a partir deste endereço. Aguarde "
                                      "Muitas tentativas para este e-mail. Aguarde ")
                                    repo/minutos-bloqueio " minutos e tente de novo.")}))

(defn login
  "POST /login — abre a sessão por cookie; 429 quando o e-mail ou o IP está
  bloqueado (padaria.services.usuarios/entrar!), 401 com senha errada."
  [req]
  (let [{:keys [senha proximo]} (:form req)
        email (str/trim (str (get-in req [:form :email])))
        r (servico/entrar! (:db req) email (str senha) (ip-cliente req))]
    (cond
      (:token r) (resp/com-cookie (resp/redirecionar (destino-seguro proximo))
                                  cookie-sessao (:token r) duracao-sessao)
      (:bloqueado r) (bloqueado req email proximo (:bloqueado r))
      :else (pagina-login req 401 {:email email :proximo proximo :erro "E-mail ou senha inválidos."}))))

(defn logout
  "POST /logout"
  [req]
  (servico/sair! (:db req) (:usuario req) (get-in req [:cookies cookie-sessao]))
  (resp/apagar-cookie (resp/redirecionar "/login") cookie-sessao))

(defn index
  "GET /usuarios (admin)"
  [req]
  (let [dados {:usuarios (repo/listar (:db req)) :msg (get-in req [:query :msg])}]
    (resp/pagina req 200 "usuarios" (assoc dados :mensagem (get view/mensagens (:msg dados))) #(view/lista (assoc dados :usuario (:usuario req))))))

(defn novo
  "GET /usuarios/novo (admin)"
  [req]
  (formulario req 200 {:campos {:papel "atendente"} :erros {}}))

(defn criar
  "POST /usuarios (admin) — e-mail duplicado vira erro de campo (SQLSTATE 23505)."
  [req]
  (let [r (usuario/validar (:form req))
        form-erro (fn [erros campos]
                    (formulario req 422 {:campos (dissoc campos :senha) :erros erros}))]
    (if-let [u (:usuario r)]
      (if (= :repetido (servico/criar! (:db req) (:usuario req) u))
        (form-erro {:email "Já existe um usuário com este e-mail."} (dissoc u :senha))
        (resp/redirecionar "/usuarios?msg=criado"))
      (form-erro (:erros r) (:campos r)))))

(defn excluir
  "POST /usuarios/:id/excluir (admin) — não permite excluir a si mesmo."
  [req]
  (let [id (id-param req)]
    (cond
      (nil? id) (resp/redirecionar "/usuarios")
      (= :proprio (servico/excluir! (:db req) (:usuario req) id)) (resp/redirecionar "/usuarios?msg=proprio")
      :else (resp/redirecionar "/usuarios?msg=excluido"))))
