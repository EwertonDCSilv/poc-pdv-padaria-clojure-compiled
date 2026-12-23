;; padaria.services.usuarios — login, sessão, cadastro de usuários e troca de
;; senha, com auditoria.
;;
;; O login recusa sem calcular o PBKDF2 depois de `repo/limite-falhas` senhas
;; erradas para o mesmo e-mail, ou de `repo/limite-falhas-ip` a partir do mesmo
;; IP (só quando o proxy é confiável), por `repo/minutos-bloqueio` minutos.
(ns padaria.services.usuarios
  (:require [padaria.db.postgres :as pg]
            [padaria.repository.auditoria :as aud]
            [padaria.repository.usuarios :as repo]))

(defn entrar!
  "Confere `email` e `senha`, vindo de `ip` (nil sem proxy confiável).
  Devolve {:usuario u :token t} com a sessão aberta, {:bloqueado :ip},
  {:bloqueado :email} ou :falhou."
  [db email senha ip]
  (cond
    (>= (repo/falhas-recentes-ip db ip) repo/limite-falhas-ip)
    (do (aud/registrar! db nil "sessao.bloqueada" nil nil (str "ip " ip))
        {:bloqueado :ip})

    (>= (repo/falhas-recentes db email) repo/limite-falhas)
    (do (aud/registrar! db nil "sessao.bloqueada" nil nil (str "e-mail " email))
        {:bloqueado :email})

    :else
    (if-let [u (repo/autenticar db email senha)]
      (do (repo/limpar-falhas! db email)
          (aud/registrar! db u "sessao.login" "usuario" (:id u) nil)
          {:usuario u :token (repo/abrir-sessao! db (:id u))})
      (do (repo/registrar-falha! db email ip)
          (aud/registrar! db nil "sessao.falha" nil nil (str "e-mail " email))
          :falhou))))

(defn sair!
  "Encerra a sessão `token` e audita, se havia `usuario`."
  [db usuario token]
  (repo/fechar-sessao! db token)
  (when usuario
    (aud/registrar! db usuario "sessao.logout" "usuario" (:id usuario) nil)))

(defn criar!
  "Cadastra o usuário `u` (validado). Devolve {:id id}, ou :repetido se o
  e-mail já existe."
  [db admin u]
  (try
    (let [id (repo/criar! db u)]
      (aud/registrar! db admin "usuario.criar" "usuario" id (str (:email u) " (" (:papel u) ")"))
      {:id id})
    (catch Exception e
      (if (pg/violacao-unicidade? e)
        :repetido
        (throw e)))))

(defn excluir!
  "Remove o usuário `id`; ninguém exclui a si mesmo. Devolve :excluido ou
  :proprio."
  [db admin id]
  (if (= id (:id admin))
    :proprio
    (do (repo/excluir! db id)
        (aud/registrar! db admin "usuario.excluir" "usuario" id nil)
        :excluido)))

(defn- erros-senha
  [db u {:keys [atual nova confirmacao]}]
  (reduce (fn [acc [k msg]] (if msg (assoc acc k msg) acc))
          {}
          [[:atual (when-not (repo/autenticar db (:email u) (str atual)) "Senha atual incorreta.")]
           [:nova (when (< (count (str nova)) 8) "A nova senha precisa de pelo menos 8 caracteres.")]
           [:confirmacao (when-not (= nova confirmacao) "A confirmação não confere.")]]))

(defn trocar-senha!
  "Troca a senha de `u` ({:atual :nova :confirmacao}) e encerra as outras
  sessões, mantendo `token`. Devolve :trocada ou {:erros e}."
  [db u campos token]
  (let [erros (erros-senha db u campos)]
    (if (seq erros)
      {:erros erros}
      (do (pg/transacao db (fn [tx]
                             (repo/trocar-senha! tx (:id u) (:nova campos) token)
                             (aud/registrar! tx u "usuario.senha" "usuario" (:id u) "troca da própria senha")))
          :trocada))))
