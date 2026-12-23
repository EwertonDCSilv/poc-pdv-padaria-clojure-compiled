;; padaria.view.produtos-test — testes unitários de padaria.view.produtos.
(ns padaria.view.produtos-test
  (:require [clojure.string :as str]
            [padaria.teste :refer [verificar]]
            [padaria.view.layout :as layout]
            [padaria.view.produtos :as view]))

(def ^:private admin {:id 1 :nome "Ana" :papel "admin"})

(def ^:private atendente {:id 2 :nome "Bia" :papel "atendente"})

(defn- lista-html [usuario]
  (view/lista {:usuario usuario
               :produtos [{:id 1 :nome "<b>Bolo</b>" :categoria "Bolos" :preco "28.00" :estoque 6}]
               :termo "" :msg "criado" :resumo {:produtos 1 :unidades 6} :loja "Matriz"}))

(defn- testar-views []
  (verificar "escape de HTML" "&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;"
             (layout/h "<script>alert('x')</script> & \""))
  (let [html (lista-html atendente)]
    (verificar "lista escapa o nome" true (str/includes? html "&lt;b&gt;Bolo&lt;/b&gt;"))
    (verificar "lista não injeta HTML do usuário" false (str/includes? html "<b>Bolo</b>"))
    (verificar "lista mostra a mensagem de sucesso" true (str/includes? html "Produto cadastrado."))
    (verificar "lista destaca estoque baixo" true (str/includes? html "num baixo"))
    (verificar "atendente não vê excluir nem usuários" [false false]
               [(str/includes? html "/excluir") (str/includes? html "href=\"/usuarios\"")]))
  (let [html (lista-html admin)]
    (verificar "admin vê excluir e usuários" [true true]
               [(str/includes? html "/produtos/1/excluir") (str/includes? html "href=\"/usuarios\"")]))
  (let [html (view/formulario admin {:id 9 :campos {:nome "x\"y"} :erros {:preco "Preço inválido"}})]
    (verificar "formulário de edição posta para o id" true (str/includes? html "action=\"/produtos/9\""))
    (verificar "valor de atributo escapado" true (str/includes? html "value=\"x&quot;y\""))
    (verificar "erro de campo exibido" true (str/includes? html "Preço inválido")))
  (verificar "página sem usuário não tem navegação" false
             (str/includes? (layout/pagina nil "x" "") "<nav>"))
  (let [html (layout/pagina {:nome "Ana\"<script>" :papel "admin"} "Produtos" "<h2>Catálogo</h2>")]
    (verificar "fallback escapa o nome do usuário" true
               (str/includes? html "Ana&quot;&lt;script&gt;"))
    (verificar "React usa arquivos estáticos locais" [true true]
               [(str/includes? html "src=\"/assets/app.js\"")
                (str/includes? html "href=\"/assets/app.css\"")])
    (verificar "conteúdo permanece disponível antes do React" true
               (str/includes? html "<main id=\"page-content\" tabindex=\"-1\"><h2>Catálogo</h2></main>"))))

(defn testar
  "Executa os testes de padaria.view.produtos."
  []
  (testar-views))
