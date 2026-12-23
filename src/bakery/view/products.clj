;; bakery.view.products — páginas do CRUD de produtos (camada View).
;;
;; Funções de dados -> string HTML. Preços são formatados com NumberFormat
;; pt-BR (bakery.util.format, via JVM).
(ns bakery.view.products
  (:require [clojure.string :as str]
            [bakery.util.format :as format]
            [bakery.model.product :as product]
            [bakery.view.layout :refer [h page flash]]))

(def messages
  {"created" "Produto cadastrado."
   "updated" "Produto atualizado."
   "deleted" "Produto excluído."
   "moved" "Lançamento registrado no livro de estoque."})

(defn- delete-button
  [user p]
  (if (= "admin" (:role user))
    (str "<form method=\"post\" action=\"/products/" (:id p) "/delete\""
         " onsubmit=\"return confirm('Excluir este produto?')\">"
         "<button class=\"btn danger\" type=\"submit\">Excluir</button></form>")
    ""))

(defn- line
  [user p]
  (str "<tr><td><a href=\"/products/" (:id p) "\">" (h (:name p)) "</a></td>"
       "<td>" (h (:category p)) "</td>"
       "<td class=\"num\">" (h (format/currency (:price p))) "</td>"
       "<td class=\"num" (if (product/low-stock? p) " low" "") "\">" (:stock p) "</td>"
       "<td><div class=\"actions\"><a class=\"btn sec\" href=\"/products/" (:id p) "/edit\">Editar</a>"
       (delete-button user p) "</div></td></tr>"))

(defn- search
  [term]
  (str "<form method=\"get\" action=\"/products\" class=\"actions\">"
       "<input name=\"q\" aria-label=\"Buscar produto por nome\" placeholder=\"Buscar produto por nome…\" value=\"" (h term) "\">"
       "<button class=\"btn sec\" type=\"submit\">Buscar</button>"
       "<a class=\"btn\" href=\"/products/new\">+ Novo produto</a></form>"))

(defn listing
  "Página de listagem. `data`: {:user :products :term :msg :summary :store}."
  [{:keys [user products term msg summary store]}]
  (page
   user "Produtos"
   (str (flash messages msg)
        "<h2>Produtos</h2>"
        "<p class=\"page-description\">Seu catálogo organizado, do forno ao balcão.</p>"
        "<section class=\"stats\" aria-label=\"Resumo do estoque\">"
        "<div class=\"stat\"><span class=\"stat-label\">Produtos cadastrados</span><strong>" (:products summary) "</strong><small>No catálogo da padaria</small></div>"
        "<div class=\"stat\"><span class=\"stat-label\">Unidades em estoque</span><strong>" (:units summary) "</strong><small>Na loja " (h store) "</small></div>"
        "<div class=\"stat\"><span class=\"stat-label\">Estoque baixo</span><strong>" (count (filter product/low-stock? products)) "</strong><small>Produtos com menos de 10 unidades nesta busca</small></div></section>"
        "<section class=\"panel\"><div class=\"panel-heading\"><div><h3>Catálogo de produtos</h3><p>Consulte preços e acompanhe seu estoque.</p></div>"
        "<span class=\"tag\">" (count products) " produtos encontrados</span></div>"
        "<div class=\"toolbar\">" (search term) "</div>"
        (if (empty? products)
          "<p class=\"empty-state\">Nenhum produto encontrado. Cadastre um produto ou tente outra busca.</p>"
          (str "<div class=\"table-scroll\"><table><thead><tr><th>PRODUTO</th><th>CATEGORIA</th><th class=\"num\">PREÇO</th>"
               "<th class=\"num\">ESTOQUE</th><th>AÇÕES</th></tr></thead><tbody>"
               (str/join "" (map #(line user %) products))
               "</tbody></table></div>")) "</section>")))

(defn- movements-html
  [movements]
  (if (empty? movements)
    "<p class=\"empty-state\">Nenhum movimento registrado.</p>"
    (str "<div class=\"table-scroll\"><table><thead><tr><th>QUANDO</th><th>TIPO</th><th class=\"num\">QTD.</th>"
         "<th class=\"num\">SALDO</th><th>MOTIVO</th><th>POR</th></tr></thead><tbody>"
         (str/join "" (map (fn [m]
                             (str "<tr><td>" (h (format/date-time (:created_at m))) "</td><td>" (h (get product/kind-labels (:kind m) (:kind m))) "</td>"
                                  "<td class=\"num\">" (:quantity m) "</td><td class=\"num\">" (:balance m) "</td>"
                                  "<td>" (h (or (:reason m) (:reference m))) "</td><td>" (h (:user m)) "</td></tr>"))
                           movements))
         "</tbody></table></div>")))

(defn- entry-html
  [p kinds error fields]
  (str "<form class=\"form-card\" method=\"post\" action=\"/products/" (:id p) "/stock\">"
       "<h3>Lançar no estoque</h3>"
       (if error (str "<p class=\"alert\">" (h error) "</p>") "")
       "<label for=\"kind\">Tipo</label><select id=\"kind\" name=\"kind\">"
       (str/join "" (map (fn [t] (str "<option value=\"" (h (:value t)) "\"" (if (= (:value t) (:kind fields)) " selected" "")
                                      ">" (h (:label t)) "</option>"))
                         kinds))
       "</select><label for=\"quantity\">Quantidade</label>"
       "<input id=\"quantity\" name=\"quantity\" inputmode=\"numeric\" value=\"" (h (:quantity fields)) "\" required>"
       "<label for=\"reason\">Motivo</label><input id=\"reason\" name=\"reason\" maxlength=\"200\" value=\"" (h (:reason fields)) "\" required>"
       "<p><button class=\"btn\" type=\"submit\">Lançar</button></p></form>"))

(defn detail
  "Página de um produto: dados, lançamento manual e livro de estoque.
  `data`: {:product :movements :stores :store :movement_kinds :error :fields
  :message}. Estoque, lançamento e livro são da loja da sessão (:store)."
  [user {p :product :keys [movements stores store movement_kinds error fields message]}]
  (page
   user (:name p)
   (str (if message (str "<p class=\"flash\">" (h message) "</p>") "")
        "<h2>" (h (:name p)) "</h2><div class=\"detail-card\">"
        "<p><strong>Categoria:</strong> " (h (:category p)) "</p>"
        "<p><strong>Preço:</strong> " (h (format/currency (:price p))) "</p>"
        "<p><strong>Estoque em " (h store) ":</strong> " (:stock p) " unidades (mínimo " (:minimum_stock p) ")"
        (if (product/low-stock? p) " <span class=\"low\">(baixo)</span>" "") "</p>"
        "<div class=\"actions\"><a class=\"btn sec\" href=\"/products\">Voltar</a>"
        "<a class=\"btn\" href=\"/products/" (:id p) "/edit\">Editar</a>"
        (delete-button user p) "</div></div>"
        (entry-html p movement_kinds error fields)
        "<section class=\"panel\"><div class=\"panel-heading\"><h3>Livro de estoque · " (h store) "</h3></div>"
        (movements-html movements) "</section>"
        (if (> (count stores) 1)
          (str "<section class=\"panel\"><div class=\"panel-heading\"><h3>Estoque nas lojas</h3></div>"
               "<div class=\"table-scroll\"><table><thead><tr><th>LOJA</th><th class=\"num\">ESTOQUE</th></tr></thead><tbody>"
               (str/join "" (map (fn [l] (str "<tr><td>" (h (:store l)) "</td><td class=\"num" (if (:low l) " low" "") "\">"
                                              (:stock l) "</td></tr>"))
                                 stores))
               "</tbody></table></div></section>")
          ""))))

(defn- field-error
  [errors k]
  (if-let [msg (get errors k)]
    (str "<div class=\"error\">" (h msg) "</div>")
    ""))

(defn- text-field
  [label k value errors attrs]
  (str "<label for=\"" (name k) "\">" label "</label>"
       "<input id=\"" (name k) "\" name=\"" (name k) "\" value=\"" (h value) "\" " attrs ">"
       (field-error errors k)))

(defn- option
  [selected c]
  (str "<option" (if (= c selected) " selected" "") ">" (h c) "</option>"))

(defn- category-field
  [value errors]
  (str "<label for=\"category\">Categoria</label><select id=\"category\" name=\"category\">"
       "<option value=\"\">Selecione…</option>"
       (str/join "" (map #(option value %) product/categories))
       "</select>" (field-error errors :category)))

(defn form-page
  "Formulário de criação (sem :id) ou edição. `data`: {:id :fields :errors}."
  [user {:keys [id fields errors]}]
  (let [title (if id "Editar produto" "Novo produto")
        action (if id (str "/products/" id) "/products")]
    (page
     user title
     (str "<h2>" title "</h2>"
          "<p class=\"page-description\">Mantenha as informações do seu catálogo em dia.</p>"
          "<form class=\"form-card\" method=\"post\" action=\"" action "\">"
          (text-field "Nome" :name (:name fields) errors "maxlength=\"120\" required")
          (category-field (:category fields) errors)
          (text-field "Preço (R$)" :price (:price fields) errors "inputmode=\"decimal\" placeholder=\"4,50\"")
          (text-field "Estoque" :stock (:stock fields) errors "inputmode=\"numeric\" placeholder=\"0\"")
          (text-field "Estoque mínimo" :minimum_stock (:minimum_stock fields) errors "inputmode=\"numeric\" placeholder=\"10\"")
          "<p class=\"actions\"><button class=\"btn\" type=\"submit\">Salvar</button>"
          "<a class=\"btn sec\" href=\"/products\">Cancelar</a></p></form>"))))

(defn not-found
  "Página 404."
  [user]
  (page user "Não encontrado"
          "<h2>Não encontrado</h2><p><a href=\"/products\">Voltar para os produtos</a></p>"))

(defn forbidden
  "Página 403, com o motivo padrão (papel de administrador) ou `reason`."
  ([user] (forbidden user "Esta ação exige o papel de administrador."))
  ([user reason]
   (page user "Acesso negado"
           (str "<h2>Acesso negado</h2><p>" (h reason) "</p>"))))
