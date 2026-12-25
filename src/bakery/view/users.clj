;; bakery.view.users — login e administração de usuários.
(ns bakery.view.users
  (:require [clojure.string :as str]
            [bakery.model.user :as user]
            [bakery.view.layout :refer [h page flash]]))

(defn login
  "Formulário de login. `data`: {:email :error :next}."
  [{:keys [email error next]}]
  (page
   nil "Entrar"
   (str "<h2>Entrar</h2>"
        (if error (str "<p class=\"alert\">" (h error) "</p>") "")
        "<form method=\"post\" action=\"/login\">"
        "<input type=\"hidden\" name=\"next\" value=\"" (h next) "\">"
        "<label for=\"email\">E-mail</label><input id=\"email\" name=\"email\" type=\"email\" value=\"" (h email) "\" required>"
        "<label for=\"password\">Senha</label><input id=\"password\" name=\"password\" type=\"password\" required>"
        "<p><button class=\"btn\" type=\"submit\">Entrar</button></p></form>")))

(def messages
  {"created" "Usuário criado."
   "deleted" "Usuário excluído."
   "own" "Você não pode excluir o próprio usuário."})

(defn- line
  [current u]
  (str "<tr><td>" (h (:name u)) "</td><td>" (h (:email u)) "</td><td>" (h (get user/role-labels (:role u) (:role u))) "</td><td>"
       (if (= (:id current) (:id u))
         "<span class=\"user\">você</span>"
         (str "<form method=\"post\" action=\"/users/" (:id u) "/delete\""
              " onsubmit=\"return confirm('Excluir este usuário?')\">"
              "<button class=\"btn danger\" type=\"submit\">Excluir</button></form>"))
       "</td></tr>"))

(defn listing
  [{:keys [user users msg]}]
  (page
   user "Usuários"
   (str (flash messages msg)
        "<h2>Usuários</h2><p class=\"page-description\">As pessoas que fazem sua padaria acontecer.</p>"
        "<section class=\"panel\"><div class=\"panel-heading\"><div><h3>Sua equipe</h3><p>Gerencie as contas e os níveis de acesso.</p></div>"
        "<a class=\"btn\" href=\"/users/new\">+ Novo usuário</a></div>"
        "<div class=\"table-scroll\"><table><thead><tr><th>NOME</th><th>E-MAIL</th><th>PAPEL</th><th>AÇÕES</th></tr></thead><tbody>"
        (str/join "" (map #(line user %) users))
        "</tbody></table></div></section>")))

(defn- field-error [errors k]
  (if-let [m (get errors k)] (str "<div class=\"error\">" (h m) "</div>") ""))

(defn form-page
  [{:keys [user fields errors]}]
  (page
   user "Novo usuário"
   (str "<h2>Novo usuário</h2><p class=\"page-description\">Adicione uma pessoa à sua equipe.</p>"
        "<form class=\"form-card\" method=\"post\" action=\"/users\">"
        "<label for=\"name\">Nome</label><input id=\"name\" name=\"name\" value=\"" (h (:name fields)) "\" required>"
        (field-error errors :name)
        "<label for=\"email\">E-mail</label><input id=\"email\" name=\"email\" value=\"" (h (:email fields)) "\" required>"
        (field-error errors :email)
        "<label for=\"password\">Senha</label><input id=\"password\" name=\"password\" type=\"password\" required>"
        (field-error errors :password)
        "<label for=\"role\">Papel</label><select id=\"role\" name=\"role\">"
        (str/join "" (map (fn [[v label]] (str "<option value=\"" v "\"" (if (= v (:role fields)) " selected" "") ">" label "</option>"))
                          (user/role-options)))
        "</select>" (field-error errors :role)
        "<p class=\"actions\"><button class=\"btn\" type=\"submit\">Salvar</button>"
        "<a class=\"btn sec\" href=\"/users\">Cancelar</a></p></form>")))
