;; padaria.repository.usuarios — persistência de usuários e sessões.
(ns padaria.repository.usuarios
  (:require [padaria.db.postgres :as pg]
            [padaria.util.seguranca :as seg]))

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
  "Usuário dono do token de sessão válido, ou nil. Traz também o terminal do
  PDV escolhido na sessão (:terminal_id, :terminal, :loja_id, :loja), nil
  quando não há escolha ou o terminal foi desativado, e a loja em que a
  sessão trabalha (:loja_atual_id, :loja_atual): a do terminal, ou a Matriz
  (menor id) sem terminal."
  [db token]
  (when (and token (re-matches #"[0-9a-f]{64}" token))
    (pg/consultar-um db (str "SELECT u.id, u.nome, u.email, u.papel, t.id AS terminal_id, t.nome AS terminal,"
                             " l.id AS loja_id, l.nome AS loja,"
                             " COALESCE(l.id, m.id) AS loja_atual_id, COALESCE(l.nome, m.nome) AS loja_atual"
                             " FROM sessoes s"
                             " JOIN usuarios u ON u.id = s.usuario_id"
                             " LEFT JOIN terminais t ON t.id = s.terminal_id AND t.ativo"
                             " LEFT JOIN lojas l ON l.id = t.loja_id"
                             " LEFT JOIN lojas m ON m.id = (SELECT min(id) FROM lojas)"
                             " WHERE s.token = ? AND s.expira_em > now()")
                     [token])))

(defn escolher-terminal!
  "Grava o terminal do PDV da sessão `token`."
  [db token terminal-id]
  (pg/executar! db "UPDATE sessoes SET terminal_id = ? WHERE token = ?" [terminal-id (str token)]))

(def limite-falhas
  "Senhas erradas seguidas que bloqueiam um e-mail por `minutos-bloqueio`."
  5)

(def minutos-bloqueio 15)

(def limite-falhas-ip
  "Senhas erradas a partir do mesmo IP (qualquer e-mail) que bloqueiam o IP
  por `minutos-bloqueio`. Mais alto que o limite por e-mail: uma loja inteira
  pode sair pelo mesmo endereço."
  20)

(defn falhas-recentes-ip
  "Senhas erradas a partir de `ip` nos últimos `minutos-bloqueio` minutos; 0
  sem IP conhecido."
  [db ip]
  (if ip
    (:n (pg/consultar-um db (str "SELECT COUNT(*) AS n FROM login_falhas WHERE ip = ?"
                                 " AND criado_em > now() - make_interval(mins => ?::int)")
                         [ip minutos-bloqueio]))
    0))

(defn falhas-recentes
  "Senhas erradas para `email` nos últimos `minutos-bloqueio` minutos."
  [db email]
  (:n (pg/consultar-um db (str "SELECT COUNT(*) AS n FROM login_falhas WHERE lower(email) = lower(?)"
                               " AND criado_em > now() - make_interval(mins => ?::int)")
                       [email minutos-bloqueio])))

(defn registrar-falha!
  "Conta uma senha errada para `email` (e `ip`, quando conhecido) e descarta
  falhas com mais de um dia."
  [db email ip]
  (pg/executar! db "DELETE FROM login_falhas WHERE criado_em < now() - interval '1 day'" [])
  (pg/executar! db "INSERT INTO login_falhas (email, ip) VALUES (?, ?)" [email ip]))

(defn limpar-falhas!
  "Zera as falhas de `email` depois de um login certo."
  [db email]
  (pg/executar! db "DELETE FROM login_falhas WHERE lower(email) = lower(?)" [email]))

(defn fechar-sessao!
  [db token]
  (pg/executar! db "DELETE FROM sessoes WHERE token = ?" [(str token)]))

(defn trocar-senha!
  "Grava o hash PBKDF2 da `nova` senha e encerra as outras sessões do
  usuário (mantém a sessão `token-atual`)."
  [db id nova token-atual]
  (pg/executar! db "UPDATE usuarios SET senha_hash = ? WHERE id = ?" [(seg/hash-senha nova) id])
  (pg/executar! db "DELETE FROM sessoes WHERE usuario_id = ? AND token <> ?" [id (str token-atual)]))
