;; padaria.view.componentes — peças HTML das páginas sem JavaScript.
;;
;; O React é a interface principal; estas funções montam a versão HTML que o
;; servidor entrega antes do JS carregar (ou sem JS). Todo texto dinâmico passa
;; por `h`; células de `tabela` já chegam escapadas.
(ns padaria.view.componentes
  (:require [clojure.string :as str]
            [padaria.util.formato :as formato]
            [padaria.view.layout :refer [h]]))

(defn moeda [v] (h (formato/moeda (or v "0"))))

(defn data-hora [iso] (if (str/blank? (str iso)) "" (h (formato/data-hora iso))))

(defn tag [status] (str "<span class=\"tag " (h status) "\">" (h status) "</span>"))

(defn link [href rotulo & [classe]]
  (str "<a class=\"btn " (or classe "sec") "\" href=\"" (h href) "\">" (h rotulo) "</a>"))

(defn oculto [nome valor]
  (str "<input type=\"hidden\" name=\"" (h nome) "\" value=\"" (h valor) "\">"))

(defn form-post
  "Formulário POST para `acao`; `confirmacao` pede confirmação no navegador."
  [acao conteudo & [confirmacao classe]]
  (str "<form method=\"post\" action=\"" (h acao) "\""
       (if classe (str " class=\"" classe "\"") "")
       (if confirmacao (str " onsubmit=\"return confirm('" (h confirmacao) "')\"") "")
       ">" conteudo "</form>"))

(defn botao [rotulo & [classe]]
  (str "<button class=\"btn " (or classe "") "\" type=\"submit\">" (h rotulo) "</button>"))

(defn- msg-erro [msg] (if msg (str "<div class=\"erro\">" (h msg) "</div>") ""))

(defn campo
  "Rótulo + input. `opts`: {:nome :rotulo :valor :erro :tipo :attrs}."
  [{:keys [nome rotulo valor erro tipo attrs]}]
  (str "<label for=\"" (h nome) "\">" (h rotulo) "</label>"
       "<input id=\"" (h nome) "\" name=\"" (h nome) "\" type=\"" (or tipo "text") "\" value=\"" (h valor) "\" "
       (or attrs "") ">" (msg-erro erro)))

(defn selecao
  "Rótulo + select. `opcoes`: [[valor rótulo]]."
  [{:keys [nome rotulo valor erro opcoes]}]
  (str "<label for=\"" (h nome) "\">" (h rotulo) "</label><select id=\"" (h nome) "\" name=\"" (h nome) "\">"
       (str/join "" (map (fn [[v r]] (str "<option value=\"" (h v) "\"" (if (= v valor) " selected" "") ">" (h r) "</option>"))
                         opcoes))
       "</select>" (msg-erro erro)))

(defn tabela
  "Tabela com `cabecalhos` (strings) e `linhas` (vetores de células HTML)."
  [cabecalhos linhas & [vazio]]
  (if (empty? linhas)
    (str "<p class=\"empty-state\">" (h (or vazio "Nada por aqui.")) "</p>")
    (str "<div class=\"table-scroll\"><table><thead><tr>"
         (str/join "" (map #(str "<th>" (h %) "</th>") cabecalhos))
         "</tr></thead><tbody>"
         (str/join "" (map (fn [cels] (str "<tr>" (str/join "" (map #(str "<td>" % "</td>") cels)) "</tr>")) linhas))
         "</tbody></table></div>")))

(defn stats
  "Cartões de indicadores: [[rótulo valor dica]]."
  [itens]
  (str "<section class=\"stats\">"
       (str/join "" (map (fn [[r v d]] (str "<div class=\"stat\"><span class=\"stat-label\">" (h r) "</span>"
                                            "<strong>" (h v) "</strong><small>" (h d) "</small></div>"))
                         itens))
       "</section>"))

(defn painel
  "Seção com título e conteúdo."
  [titulo conteudo]
  (str "<section class=\"panel\"><div class=\"panel-heading\"><h3>" (h titulo) "</h3></div>"
       "<div class=\"panel-body\">" conteudo "</div></section>"))

(defn cabecalho [titulo descricao]
  (str "<h2>" (h titulo) "</h2>" (if descricao (str "<p class=\"page-description\">" (h descricao) "</p>") "")))

(defn aviso [texto & [alerta?]]
  (if (str/blank? (str texto)) "" (str "<p class=\"" (if alerta? "alerta" "flash") "\">" (h texto) "</p>")))
