;; bakery.services.users — login, sessão, cadastro de usuários e troca de
;; senha, com auditoria.
;;
;; O login recusa sem calcular o PBKDF2 depois de `repo/failure-limit` senhas
;; erradas para o mesmo e-mail, ou de `repo/ip-failure-limit` a partir do mesmo
;; IP (só quando o proxy é confiável), por `repo/lockout-minutes` minutos.
(ns bakery.services.users
  (:require [bakery.db.postgres :as pg]
            [bakery.repository.audit :as audit]
            [bakery.repository.users :as repo]))

(defn login!
  "Confere `email` e `password`, vindo de `ip` (nil sem proxy confiável).
  Devolve {:user u :token t} com a sessão aberta, {:locked :ip},
  {:locked :email} ou :failed."
  [db email password ip]
  (cond
    (>= (repo/recent-ip-failures db ip) repo/ip-failure-limit)
    (do (audit/record! db nil "session.locked" nil nil (str "ip " ip))
        {:locked :ip})

    (>= (repo/recent-failures db email) repo/failure-limit)
    (do (audit/record! db nil "session.locked" nil nil (str "e-mail " email))
        {:locked :email})

    :else
    (if-let [u (repo/authenticate db email password)]
      (do (repo/clear-failures! db email)
          (audit/record! db u "session.login" "user" (:id u) nil)
          {:user u :token (repo/open-session! db (:id u))})
      (do (repo/record-failure! db email ip)
          (audit/record! db nil "session.failure" nil nil (str "e-mail " email))
          :failed))))

(defn logout!
  "Encerra a sessão `token` e audita, se havia `user`."
  [db user token]
  (repo/close-session! db token)
  (when user
    (audit/record! db user "session.logout" "user" (:id user) nil)))

(defn create!
  "Cadastra o usuário `u` (validado). Devolve {:id id}, ou :duplicate se o
  e-mail já existe."
  [db admin u]
  (try
    (let [id (repo/create! db u)]
      (audit/record! db admin "user.create" "user" id (str (:email u) " (" (:role u) ")"))
      {:id id})
    (catch Exception e
      (if (pg/uniqueness-violation? e)
        :duplicate
        (throw e)))))

(defn delete!
  "Remove o usuário `id`; ninguém exclui a si mesmo. Devolve :deleted ou
  :own."
  [db admin id]
  (if (= id (:id admin))
    :own
    (do (repo/delete! db id)
        (audit/record! db admin "user.delete" "user" id nil)
        :deleted)))

(defn- password-errors
  [db u {:keys [current new confirmation]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:current (when-not (repo/authenticate db (:email u) (str current)) "Senha atual incorreta.")]
           [:new (when (< (count (str new)) 8) "A nova senha precisa de pelo menos 8 caracteres.")]
           [:confirmation (when-not (= new confirmation) "A confirmação não confere.")]]))

(defn change-password!
  "Troca a senha de `u` ({:current :new :confirmation}) e encerra as outras
  sessões, mantendo `token`. Devolve :changed ou {:errors e}."
  [db u fields token]
  (let [errors (password-errors db u fields)]
    (if (seq errors)
      {:errors errors}
      (do (pg/transaction db (fn [tx]
                             (repo/change-password! tx (:id u) (:new fields) token)
                             (audit/record! tx u "user.password" "user" (:id u) "troca da própria senha")))
          :changed))))
