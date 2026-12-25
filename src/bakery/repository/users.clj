;; bakery.repository.users — persistência de usuários e sessões.
(ns bakery.repository.users
  (:require [bakery.db.postgres :as pg]
            [bakery.util.security :as sec]))

(def ^:private session-hours 8)

(defn list-all
  [db]
  (pg/query db "SELECT id, name, email, role FROM users ORDER BY name, id" []))

(defn count-all
  [db]
  (:n (pg/query-one db "SELECT COUNT(*) AS n FROM users" [])))

(defn by-email
  "Usuário com o e-mail (sem diferenciar caixa), incluindo :password_hash."
  [db email]
  (pg/query-one db "SELECT id, name, email, role, password_hash FROM users WHERE lower(email) = lower(?)"
                   [email]))

(defn create!
  "Insere o usuário validado com a senha em hash PBKDF2. Devolve o id. Lança
  SQLException 23505 se o e-mail já existe."
  [db {:keys [name email password role]}]
  (:id (pg/query-one
        db
        "INSERT INTO users (name, email, password_hash, role) VALUES (?, ?, ?, ?) RETURNING id"
        [name email (sec/hash-password password) role])))

(defn delete!
  [db id]
  (= 1 (pg/run! db "DELETE FROM users WHERE id = ?" [id])))

(defn authenticate
  "Usuário (sem o hash) se `email` e `password` conferem, senão nil. Calcula um
  hash mesmo quando o e-mail não existe, para não revelar isso pelo tempo."
  [db email password]
  (let [u (by-email db email)]
    (if (and u (sec/password-matches? password (:password_hash u)))
      (dissoc u :password_hash)
      (do (when-not u (sec/hash-password password))
          nil))))

(defn open-session!
  "Cria uma sessão para o usuário `id` e devolve o token."
  [db user-id]
  (pg/run! db "DELETE FROM sessions WHERE expires_at < now()" [])
  (let [token (sec/token)]
    (pg/run! db (str "INSERT INTO sessions (token, user_id, expires_at)"
                          " VALUES (?, ?, now() + make_interval(hours => ?::int))")
                  [token user-id session-hours])
    token))

(defn session-user
  "Usuário dono do token de sessão válido, ou nil. Traz também o terminal do
  PDV escolhido na sessão (:terminal_id, :terminal, :store_id, :store), nil
  quando não há escolha ou o terminal foi desativado, e a loja em que a
  sessão trabalha (:current_store_id, :current_store): a do terminal, ou a Matriz
  (menor id) sem terminal."
  [db token]
  (when (and token (re-matches #"[0-9a-f]{64}" token))
    (pg/query-one db (str "SELECT u.id, u.name, u.email, u.role, t.id AS terminal_id, t.name AS terminal,"
                             " l.id AS store_id, l.name AS store,"
                             " COALESCE(l.id, m.id) AS current_store_id, COALESCE(l.name, m.name) AS current_store"
                             " FROM sessions s"
                             " JOIN users u ON u.id = s.user_id"
                             " LEFT JOIN terminals t ON t.id = s.terminal_id AND t.active"
                             " LEFT JOIN stores l ON l.id = t.store_id"
                             " LEFT JOIN stores m ON m.id = (SELECT min(id) FROM stores)"
                             " WHERE s.token = ? AND s.expires_at > now()")
                     [token])))

(defn choose-terminal!
  "Grava o terminal do PDV da sessão `token`."
  [db token terminal-id]
  (pg/run! db "UPDATE sessions SET terminal_id = ? WHERE token = ?" [terminal-id (str token)]))

(def failure-limit
  "Senhas erradas seguidas que bloqueiam um e-mail por `lockout-minutes`."
  5)

(def lockout-minutes 15)

(def ip-failure-limit
  "Senhas erradas a partir do mesmo IP (qualquer e-mail) que bloqueiam o IP
  por `lockout-minutes`. Mais alto que o limite por e-mail: uma loja inteira
  pode sair pelo mesmo endereço."
  20)

(defn recent-ip-failures
  "Senhas erradas a partir de `ip` nos últimos `lockout-minutes` minutos; 0
  sem IP conhecido."
  [db ip]
  (if ip
    (:n (pg/query-one db (str "SELECT COUNT(*) AS n FROM login_failures WHERE ip = ?"
                                 " AND created_at > now() - make_interval(mins => ?::int)")
                         [ip lockout-minutes]))
    0))

(defn recent-failures
  "Senhas erradas para `email` nos últimos `lockout-minutes` minutos."
  [db email]
  (:n (pg/query-one db (str "SELECT COUNT(*) AS n FROM login_failures WHERE lower(email) = lower(?)"
                               " AND created_at > now() - make_interval(mins => ?::int)")
                       [email lockout-minutes])))

(defn record-failure!
  "Conta uma senha errada para `email` (e `ip`, quando conhecido) e descarta
  falhas com mais de um dia."
  [db email ip]
  (pg/run! db "DELETE FROM login_failures WHERE created_at < now() - interval '1 day'" [])
  (pg/run! db "INSERT INTO login_failures (email, ip) VALUES (?, ?)" [email ip]))

(defn clear-failures!
  "Zera as falhas de `email` depois de um login certo."
  [db email]
  (pg/run! db "DELETE FROM login_failures WHERE lower(email) = lower(?)" [email]))

(defn close-session!
  [db token]
  (pg/run! db "DELETE FROM sessions WHERE token = ?" [(str token)]))

(defn change-password!
  "Grava o hash PBKDF2 da `new` senha e encerra as outras sessões do
  usuário (mantém a sessão `current-token`)."
  [db id new current-token]
  (pg/run! db "UPDATE users SET password_hash = ? WHERE id = ?" [(sec/hash-password new) id])
  (pg/run! db "DELETE FROM sessions WHERE user_id = ? AND token <> ?" [id (str current-token)]))
