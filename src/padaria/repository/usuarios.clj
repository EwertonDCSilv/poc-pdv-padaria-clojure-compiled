;; padaria.repository.usuarios — persistência de usuários e sessões.
(ns padaria.repository.usuarios
  (:require [padaria.db.postgres :as pg]
            [padaria.seguranca :as seg]))

(def ^:private horas-sessao 8)

(defn listar
  [db]
  (pg/consultar db "SELECT id, nome, email, papel FROM usuarios ORDER BY nome, id" []))

(defn contar
  [db]
  (:n (pg/consultar-um db "SELECT COUNT(*) AS n FROM usuarios" [])))

(defn por-email
  "Usuário com o e-mail (sem diferenciar caixa), incluindo :senha_hash."
  [db email]
  (pg/consultar-um db "SELECT id, nome, email, papel, senha_hash FROM usuarios WHERE lower(email) = lower(?)"
                   [email]))

(defn criar!
  "Insere o usuário validado com a senha em hash PBKDF2. Devolve o id. Lança
  SQLException 23505 se o e-mail já existe."
  [db {:keys [nome email senha papel]}]
  (:id (pg/consultar-um
        db
        "INSERT INTO usuarios (nome, email, senha_hash, papel) VALUES (?, ?, ?, ?) RETURNING id"
        [nome email (seg/hash-senha senha) papel])))

(defn excluir!
  [db id]
  (= 1 (pg/executar! db "DELETE FROM usuarios WHERE id = ?" [id])))

(defn autenticar
  "Usuário (sem o hash) se `email` e `senha` conferem, senão nil. Calcula um
  hash mesmo quando o e-mail não existe, para não revelar isso pelo tempo."
  [db email senha]
  (let [u (por-email db email)]
    (if (and u (seg/senha-confere? senha (:senha_hash u)))
      (dissoc u :senha_hash)
      (do (when-not u (seg/hash-senha senha))
          nil))))

(defn abrir-sessao!
  "Cria uma sessão para o usuário `id` e devolve o token."
  [db usuario-id]
  (pg/executar! db "DELETE FROM sessoes WHERE expira_em < now()" [])
  (let [token (seg/token)]
    (pg/executar! db (str "INSERT INTO sessoes (token, usuario_id, expira_em)"
                          " VALUES (?, ?, now() + make_interval(hours => ?::int))")
                  [token usuario-id horas-sessao])
    token))

(defn usuario-da-sessao
  "Usuário dono do token de sessão válido, ou nil."
  [db token]
  (when (and token (re-matches #"[0-9a-f]{64}" token))
    (pg/consultar-um db (str "SELECT u.id, u.nome, u.email, u.papel FROM sessoes s"
                             " JOIN usuarios u ON u.id = s.usuario_id"
                             " WHERE s.token = ? AND s.expira_em > now()")
                     [token])))

(defn fechar-sessao!
  [db token]
  (pg/executar! db "DELETE FROM sessoes WHERE token = ?" [(str token)]))

(defn trocar-senha!
  "Grava o hash PBKDF2 da `nova` senha e encerra as outras sessões do
  usuário (mantém a sessão `token-atual`)."
  [db id nova token-atual]
  (pg/executar! db "UPDATE usuarios SET senha_hash = ? WHERE id = ?" [(seg/hash-senha nova) id])
  (pg/executar! db "DELETE FROM sessoes WHERE usuario_id = ? AND token <> ?" [id (str token-atual)]))
