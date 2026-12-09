;; padaria.view.usuarios — login e administração de usuários.
(ns padaria.view.usuarios
  (:require [clojure.string :as str]
            [padaria.model.usuario :as usuario]
            [padaria.view.layout :refer [h pagina flash]]))

(defn login
  "Formulário de login. `dados`: {:email :erro :proximo}."
  [{:keys [email erro proximo]}]
  (pagina
   nil "Entrar"
   (str "<h2>Entrar</h2>"
        (if erro (str "<p class=\"alerta\">" (h erro) "</p>") "")
        "<form method=\"post\" action=\"/login\">"
        "<input type=\"hidden\" name=\"proximo\" value=\"" (h proximo) "\">"
        "<label for=\"email\">E-mail</label><input id=\"email\" name=\"email\" type=\"email\" value=\"" (h email) "\" required>"
        "<label for=\"senha\">Senha</label><input id=\"senha\" name=\"senha\" type=\"password\" required>"
        "<p><button class=\"btn\" type=\"submit\">Entrar</button></p></form>")))

(def mensagens
  {"criado" "Usuário criado."
   "excluido" "Usuário excluído."
   "proprio" "Você não pode excluir o próprio usuário."})

(defn- linha
  [atual u]
  (str "<tr><td>" (h (:nome u)) "</td><td>" (h (:email u)) "</td><td>" (h (:papel u)) "</td><td>"
       (if (= (:id atual) (:id u))
         "<span class=\"usuario\">você</span>"
         (str "<form method=\"post\" action=\"/usuarios/" (:id u) "/excluir\""
              " onsubmit=\"return confirm('Excluir este usuário?')\">"
              "<button class=\"btn perigo\" type=\"submit\">Excluir</button></form>"))
       "</td></tr>"))

(defn lista
  [{:keys [usuario usuarios msg]}]
  (pagina
   usuario "Usuários"
   (str (flash mensagens msg)
        "<h2>Usuários</h2><p class=\"page-description\">As pessoas que fazem sua padaria acontecer.</p>"
        "<section class=\"panel\"><div class=\"panel-heading\"><div><h3>Sua equipe</h3><p>Gerencie as contas e os níveis de acesso.</p></div>"
        "<a class=\"btn\" href=\"/usuarios/novo\">+ Novo usuário</a></div>"
        "<div class=\"table-scroll\"><table><thead><tr><th>NOME</th><th>E-MAIL</th><th>PAPEL</th><th>AÇÕES</th></tr></thead><tbody>"
        (str/join "" (map #(linha usuario %) usuarios))
        "</tbody></table></div></section>")))

(defn- erro-campo [erros k]
  (if-let [m (get erros k)] (str "<div class=\"erro\">" (h m) "</div>") ""))

(defn formulario
  [{:keys [usuario campos erros]}]
  (pagina
   usuario "Novo usuário"
   (str "<h2>Novo usuário</h2><p class=\"page-description\">Adicione uma pessoa à sua equipe.</p>"
        "<form class=\"form-card\" method=\"post\" action=\"/usuarios\">"
        "<label for=\"nome\">Nome</label><input id=\"nome\" name=\"nome\" value=\"" (h (:nome campos)) "\" required>"
        (erro-campo erros :nome)
        "<label for=\"email\">E-mail</label><input id=\"email\" name=\"email\" value=\"" (h (:email campos)) "\" required>"
        (erro-campo erros :email)
        "<label for=\"senha\">Senha</label><input id=\"senha\" name=\"senha\" type=\"password\" required>"
        (erro-campo erros :senha)
        "<label for=\"papel\">Papel</label><select id=\"papel\" name=\"papel\">"
        (str/join "" (map #(str "<option" (if (= % (:papel campos)) " selected" "") ">" % "</option>")
                          usuario/papeis))
        "</select>" (erro-campo erros :papel)
        "<p class=\"acoes\"><button class=\"btn\" type=\"submit\">Salvar</button>"
        "<a class=\"btn sec\" href=\"/usuarios\">Cancelar</a></p></form>")))
