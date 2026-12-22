;; padaria.controller.usuarios — login/logout e administração de usuários.
(ns padaria.controller.usuarios
  (:require [clojure.string :as str]
            [padaria.controller.produtos :refer [id-param]]
            [padaria.db.postgres :as pg]
            [padaria.http.response :as resp]
            [padaria.model.usuario :as usuario]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.usuarios :as repo]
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
  (aud/registrar! (:db req) nil "sessao.bloqueada" nil nil
                  (if (= motivo :ip) (str "ip " (ip-cliente req)) (str "e-mail " email)))
  (pagina-login req 429 {:email email :proximo proximo
                         :erro (str (if (= motivo :ip)
                                      "Muitas tentativas a partir deste endereço. Aguarde "
                                      "Muitas tentativas para este e-mail. Aguarde ")
                                    repo/minutos-bloqueio " minutos e tente de novo.")}))

(defn login
  "POST /login — confere a senha (PBKDF2) e abre a sessão por cookie. Depois
  de `repo/limite-falhas` senhas erradas para o mesmo e-mail, ou de
  `repo/limite-falhas-ip` a partir do mesmo IP (com proxy confiável), recusa
  com 429 por `repo/minutos-bloqueio` minutos, sem calcular o PBKDF2."
  [req]
  (let [{:keys [senha proximo]} (:form req)
        email (str/trim (str (get-in req [:form :email])))
        db (:db req)
        ip (ip-cliente req)]
    (cond
      (>= (repo/falhas-recentes-ip db ip) repo/limite-falhas-ip)
      (bloqueado req email proximo :ip)

      (>= (repo/falhas-recentes db email) repo/limite-falhas)
      (bloqueado req email proximo :email)

      :else
      (if-let [u (repo/autenticar db email (str senha))]
        (do (repo/limpar-falhas! db email)
            (aud/registrar! db u "sessao.login" "usuario" (:id u) nil)
            (resp/com-cookie (resp/redirecionar (destino-seguro proximo))
                             cookie-sessao (repo/abrir-sessao! db (:id u)) duracao-sessao))
        (do (repo/registrar-falha! db email ip)
            (aud/registrar! db nil "sessao.falha" nil nil (str "e-mail " email))
            (pagina-login req 401 {:email email :proximo proximo :erro "E-mail ou senha inválidos."}))))))

(defn logout
  "POST /logout"
  [req]
  (repo/fechar-sessao! (:db req) (get-in req [:cookies cookie-sessao]))
  (when-let [u (:usuario req)]
    (aud/registrar! (:db req) u "sessao.logout" "usuario" (:id u) nil))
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
      (try
        (let [id (repo/criar! (:db req) u)]
          (aud/registrar! (:db req) (:usuario req) "usuario.criar" "usuario" id (str (:email u) " (" (:papel u) ")")))
        (resp/redirecionar "/usuarios?msg=criado")
        (catch Exception e
          (if (pg/violacao-unicidade? e)
            (form-erro {:email "Já existe um usuário com este e-mail."} (dissoc u :senha))
            (throw e))))
      (form-erro (:erros r) (:campos r)))))

(defn excluir
  "POST /usuarios/:id/excluir (admin) — não permite excluir a si mesmo."
  [req]
  (let [id (id-param req)]
    (cond
      (nil? id) (resp/redirecionar "/usuarios")
      (= id (:id (:usuario req))) (resp/redirecionar "/usuarios?msg=proprio")
      :else (do (repo/excluir! (:db req) id)
                (aud/registrar! (:db req) (:usuario req) "usuario.excluir" "usuario" id nil)
                (resp/redirecionar "/usuarios?msg=excluido")))))
