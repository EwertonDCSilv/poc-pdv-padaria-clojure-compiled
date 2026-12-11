;; padaria.view.layout — esqueleto HTML, navegação e escape de conteúdo.
;;
;; As views geram strings HTML. Todo dado vindo do usuário, do banco ou do
;; Kafka passa por `h` antes de entrar no documento.
(ns padaria.view.layout
  (:require [clojure.string :as str]))

(defn h
  "Escapa `x` para texto ou atributo HTML."
  [x]
  (str/replace (str x) #"[&<>\"']"
               {"&" "&amp;" "<" "&lt;" ">" "&gt;" "\"" "&quot;" "'" "&#39;"}))

(defn- navegacao
  [usuario]
  (if usuario
    (str "<nav><a href=\"/produtos\">Produtos</a><a href=\"/pedidos\">Pedidos iFood</a>"
         (if (= "admin" (:papel usuario)) "<a href=\"/usuarios\">Usuários</a>" "")
         "<span class=\"usuario\">" (h (:nome usuario)) " (" (h (:papel usuario)) ")</span>"
         "<form method=\"post\" action=\"/logout\"><button class=\"btn sec\" type=\"submit\">Sair</button></form>"
         "</nav>")
    ""))

(defn pagina
  "Documento HTML completo. `usuario` (ou nil) controla a navegação."
  [usuario titulo conteudo]
  (str "<!DOCTYPE html><html lang=\"pt-BR\"><head><meta charset=\"utf-8\">"
       "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
       "<title>" (h titulo) " · Padaria</title>"
       "<link rel=\"icon\" type=\"image/svg+xml\" href=\"data:image/svg+xml,%3Csvg%20xmlns%3D%22http%3A%2F%2Fwww.w3.org%2F2000%2Fsvg%22%20viewBox%3D%220%200%2032%2032%22%3E%3Crect%20width%3D%2232%22%20height%3D%2232%22%20rx%3D%229%22%20fill%3D%22%23175e48%22%2F%3E%3Cg%20transform%3D%22translate(4%204)%22%20fill%3D%22none%22%20stroke%3D%22%23fff%22%20stroke-width%3D%221.8%22%20stroke-linecap%3D%22round%22%20stroke-linejoin%3D%22round%22%3E%3Cpath%20d%3D%22M8%205a4%204%200%200%201%208%200%204%204%200%200%201%203%207v7H5v-7a4%204%200%200%201%203-7Z%22%2F%3E%3Cpath%20d%3D%22m9%2010%201%203m4-3%201%203M5%2016h14%22%2F%3E%3C%2Fg%3E%3C%2Fsvg%3E\">"
       "<link rel=\"stylesheet\" href=\"/assets/app.css\">"
       "<script type=\"module\" src=\"/assets/app.js\"></script></head><body>"
       "<div id=\"app\">"
       "<header class=\"fallback-header\"><h1><a href=\"/produtos\">🥖 Padaria</a></h1>"
       (navegacao usuario) "</header>"
       "<main id=\"page-content\" tabindex=\"-1\">" conteudo "</main>"
       "</div></body></html>"))

(defn flash
  "Parágrafo de sucesso para a mensagem `msg` de `mensagens`, ou \"\"."
  [mensagens msg]
  (if-let [texto (get mensagens msg)]
    (str "<p class=\"flash\">" (h texto) "</p>")
    ""))
