;; padaria.view.produtos — páginas do CRUD de produtos (camada View).
;;
;; Funções de dados -> string HTML. Preços são formatados com NumberFormat
;; pt-BR (padaria.util.formato, via JVM).
(ns padaria.view.produtos
  (:require [clojure.string :as str]
            [padaria.util.formato :as formato]
            [padaria.model.produto :as produto]
            [padaria.view.layout :refer [h pagina flash]]))

(def mensagens
  {"criado" "Produto cadastrado."
   "atualizado" "Produto atualizado."
   "excluido" "Produto excluído."
   "movimentado" "Lançamento registrado no livro de estoque."})

(defn- botao-excluir
  [usuario p]
  (if (= "admin" (:papel usuario))
    (str "<form method=\"post\" action=\"/produtos/" (:id p) "/excluir\""
         " onsubmit=\"return confirm('Excluir este produto?')\">"
         "<button class=\"btn perigo\" type=\"submit\">Excluir</button></form>")
    ""))

(defn- linha
  [usuario p]
  (str "<tr><td><a href=\"/produtos/" (:id p) "\">" (h (:nome p)) "</a></td>"
       "<td>" (h (:categoria p)) "</td>"
       "<td class=\"num\">" (h (formato/moeda (:preco p))) "</td>"
       "<td class=\"num" (if (produto/estoque-baixo? p) " baixo" "") "\">" (:estoque p) "</td>"
       "<td><div class=\"acoes\"><a class=\"btn sec\" href=\"/produtos/" (:id p) "/editar\">Editar</a>"
       (botao-excluir usuario p) "</div></td></tr>"))

(defn- busca
  [termo]
  (str "<form method=\"get\" action=\"/produtos\" class=\"acoes\">"
       "<input name=\"q\" aria-label=\"Buscar produto por nome\" placeholder=\"Buscar produto por nome…\" value=\"" (h termo) "\">"
       "<button class=\"btn sec\" type=\"submit\">Buscar</button>"
       "<a class=\"btn\" href=\"/produtos/novo\">+ Novo produto</a></form>"))

(defn lista
  "Página de listagem. `dados`: {:usuario :produtos :termo :msg :resumo :loja}."
  [{:keys [usuario produtos termo msg resumo loja]}]
  (pagina
   usuario "Produtos"
   (str (flash mensagens msg)
        "<h2>Produtos</h2>"
        "<p class=\"page-description\">Seu catálogo organizado, do forno ao balcão.</p>"
        "<section class=\"stats\" aria-label=\"Resumo do estoque\">"
        "<div class=\"stat\"><span class=\"stat-label\">Produtos cadastrados</span><strong>" (:produtos resumo) "</strong><small>No catálogo da padaria</small></div>"
        "<div class=\"stat\"><span class=\"stat-label\">Unidades em estoque</span><strong>" (:unidades resumo) "</strong><small>Na loja " (h loja) "</small></div>"
        "<div class=\"stat\"><span class=\"stat-label\">Estoque baixo</span><strong>" (count (filter produto/estoque-baixo? produtos)) "</strong><small>Produtos com menos de 10 unidades nesta busca</small></div></section>"
        "<section class=\"panel\"><div class=\"panel-heading\"><div><h3>Catálogo de produtos</h3><p>Consulte preços e acompanhe seu estoque.</p></div>"
        "<span class=\"tag\">" (count produtos) " produtos encontrados</span></div>"
        "<div class=\"toolbar\">" (busca termo) "</div>"
        (if (empty? produtos)
          "<p class=\"empty-state\">Nenhum produto encontrado. Cadastre um produto ou tente outra busca.</p>"
          (str "<div class=\"table-scroll\"><table><thead><tr><th>PRODUTO</th><th>CATEGORIA</th><th class=\"num\">PREÇO</th>"
               "<th class=\"num\">ESTOQUE</th><th>AÇÕES</th></tr></thead><tbody>"
               (str/join "" (map #(linha usuario %) produtos))
               "</tbody></table></div>")) "</section>")))

(defn- movimentos-html
  [movimentos]
  (if (empty? movimentos)
    "<p class=\"empty-state\">Nenhum movimento registrado.</p>"
    (str "<div class=\"table-scroll\"><table><thead><tr><th>QUANDO</th><th>TIPO</th><th class=\"num\">QTD.</th>"
         "<th class=\"num\">SALDO</th><th>MOTIVO</th><th>POR</th></tr></thead><tbody>"
         (str/join "" (map (fn [m]
                             (str "<tr><td>" (h (formato/data-hora (:criado_em m))) "</td><td>" (h (:tipo m)) "</td>"
                                  "<td class=\"num\">" (:quantidade m) "</td><td class=\"num\">" (:saldo m) "</td>"
                                  "<td>" (h (or (:motivo m) (:referencia m))) "</td><td>" (h (:usuario m)) "</td></tr>"))
                           movimentos))
         "</tbody></table></div>")))

(defn- lancamento-html
  [p tipos erro campos]
  (str "<form class=\"form-card\" method=\"post\" action=\"/produtos/" (:id p) "/estoque\">"
       "<h3>Lançar no estoque</h3>"
       (if erro (str "<p class=\"alerta\">" (h erro) "</p>") "")
       "<label for=\"tipo\">Tipo</label><select id=\"tipo\" name=\"tipo\">"
       (str/join "" (map (fn [t] (str "<option value=\"" (h (:valor t)) "\"" (if (= (:valor t) (:tipo campos)) " selected" "")
                                      ">" (h (:rotulo t)) "</option>"))
                         tipos))
       "</select><label for=\"quantidade\">Quantidade</label>"
       "<input id=\"quantidade\" name=\"quantidade\" inputmode=\"numeric\" value=\"" (h (:quantidade campos)) "\" required>"
       "<label for=\"motivo\">Motivo</label><input id=\"motivo\" name=\"motivo\" maxlength=\"200\" value=\"" (h (:motivo campos)) "\" required>"
       "<p><button class=\"btn\" type=\"submit\">Lançar</button></p></form>"))

(defn detalhe
  "Página de um produto: dados, lançamento manual e livro de estoque.
  `dados`: {:produto :movimentos :lojas :loja :tipos_movimento :erro :campos
  :mensagem}. Estoque, lançamento e livro são da loja da sessão (:loja)."
  [usuario {p :produto :keys [movimentos lojas loja tipos_movimento erro campos mensagem]}]
  (pagina
   usuario (:nome p)
   (str (if mensagem (str "<p class=\"flash\">" (h mensagem) "</p>") "")
        "<h2>" (h (:nome p)) "</h2><div class=\"detail-card\">"
        "<p><strong>Categoria:</strong> " (h (:categoria p)) "</p>"
        "<p><strong>Preço:</strong> " (h (formato/moeda (:preco p))) "</p>"
        "<p><strong>Estoque em " (h loja) ":</strong> " (:estoque p) " unidades (mínimo " (:estoque_minimo p) ")"
        (if (produto/estoque-baixo? p) " <span class=\"baixo\">(baixo)</span>" "") "</p>"
        "<div class=\"acoes\"><a class=\"btn sec\" href=\"/produtos\">Voltar</a>"
        "<a class=\"btn\" href=\"/produtos/" (:id p) "/editar\">Editar</a>"
        (botao-excluir usuario p) "</div></div>"
        (lancamento-html p tipos_movimento erro campos)
        "<section class=\"panel\"><div class=\"panel-heading\"><h3>Livro de estoque · " (h loja) "</h3></div>"
        (movimentos-html movimentos) "</section>"
        (if (> (count lojas) 1)
          (str "<section class=\"panel\"><div class=\"panel-heading\"><h3>Estoque nas lojas</h3></div>"
               "<div class=\"table-scroll\"><table><thead><tr><th>LOJA</th><th class=\"num\">ESTOQUE</th></tr></thead><tbody>"
               (str/join "" (map (fn [l] (str "<tr><td>" (h (:loja l)) "</td><td class=\"num" (if (:baixo l) " baixo" "") "\">"
                                              (:estoque l) "</td></tr>"))
                                 lojas))
               "</tbody></table></div></section>")
          ""))))

(defn- erro-campo
  [erros k]
  (if-let [msg (get erros k)]
    (str "<div class=\"erro\">" (h msg) "</div>")
    ""))

(defn- campo-texto
  [rotulo k valor erros attrs]
  (str "<label for=\"" (name k) "\">" rotulo "</label>"
       "<input id=\"" (name k) "\" name=\"" (name k) "\" value=\"" (h valor) "\" " attrs ">"
       (erro-campo erros k)))

(defn- opcao
  [selecionada c]
  (str "<option" (if (= c selecionada) " selected" "") ">" (h c) "</option>"))

(defn- campo-categoria
  [valor erros]
  (str "<label for=\"categoria\">Categoria</label><select id=\"categoria\" name=\"categoria\">"
       "<option value=\"\">Selecione…</option>"
       (str/join "" (map #(opcao valor %) produto/categorias))
       "</select>" (erro-campo erros :categoria)))

(defn formulario
  "Formulário de criação (sem :id) ou edição. `dados`: {:id :campos :erros}."
  [usuario {:keys [id campos erros]}]
  (let [titulo (if id "Editar produto" "Novo produto")
        acao (if id (str "/produtos/" id) "/produtos")]
    (pagina
     usuario titulo
     (str "<h2>" titulo "</h2>"
          "<p class=\"page-description\">Mantenha as informações do seu catálogo em dia.</p>"
          "<form class=\"form-card\" method=\"post\" action=\"" acao "\">"
          (campo-texto "Nome" :nome (:nome campos) erros "maxlength=\"120\" required")
          (campo-categoria (:categoria campos) erros)
          (campo-texto "Preço (R$)" :preco (:preco campos) erros "inputmode=\"decimal\" placeholder=\"4,50\"")
          (campo-texto "Estoque" :estoque (:estoque campos) erros "inputmode=\"numeric\" placeholder=\"0\"")
          (campo-texto "Estoque mínimo" :estoque_minimo (:estoque_minimo campos) erros "inputmode=\"numeric\" placeholder=\"10\"")
          "<p class=\"acoes\"><button class=\"btn\" type=\"submit\">Salvar</button>"
          "<a class=\"btn sec\" href=\"/produtos\">Cancelar</a></p></form>"))))

(defn nao-encontrado
  "Página 404."
  [usuario]
  (pagina usuario "Não encontrado"
          "<h2>Não encontrado</h2><p><a href=\"/produtos\">Voltar para os produtos</a></p>"))

(defn proibido
  "Página 403, com o motivo padrão (papel de administrador) ou `motivo`."
  ([usuario] (proibido usuario "Esta ação exige o papel de administrador."))
  ([usuario motivo]
   (pagina usuario "Acesso negado"
           (str "<h2>Acesso negado</h2><p>" (h motivo) "</p>"))))
