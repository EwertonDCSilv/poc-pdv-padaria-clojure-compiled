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
