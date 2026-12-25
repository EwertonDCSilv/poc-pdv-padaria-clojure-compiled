;; bakery.view.products-test — testes unitários de bakery.view.products.
(ns bakery.view.products-test
  (:require [clojure.string :as str]
            [bakery.test-support :refer [check]]
            [bakery.view.layout :as layout]
            [bakery.view.products :as view]))

(def ^:private admin {:id 1 :name "Ana" :role "admin"})

(def ^:private clerk {:id 2 :name "Bia" :role "clerk"})

(defn- listing-html [user]
  (view/listing {:user user
               :products [{:id 1 :name "<b>Bolo</b>" :category "Bolos" :price "28.00" :stock 6}]
               :term "" :msg "created" :summary {:products 1 :units 6} :store "Matriz"}))

(defn- test-views []
  (check "escape de HTML" "&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;"
             (layout/h "<script>alert('x')</script> & \""))
  (let [html (listing-html clerk)]
    (check "lista escapa o nome" true (str/includes? html "&lt;b&gt;Bolo&lt;/b&gt;"))
    (check "lista não injeta HTML do usuário" false (str/includes? html "<b>Bolo</b>"))
    (check "lista mostra a mensagem de sucesso" true (str/includes? html "Produto cadastrado."))
    (check "lista destaca estoque baixo" true (str/includes? html "num low"))
    (check "atendente não vê excluir nem usuários" [false false]
               [(str/includes? html "/delete") (str/includes? html "href=\"/users\"")]))
  (let [html (listing-html admin)]
    (check "admin vê excluir e usuários" [true true]
               [(str/includes? html "/products/1/delete") (str/includes? html "href=\"/users\"")]))
  (let [html (view/form-page admin {:id 9 :fields {:name "x\"y"} :errors {:price "Preço inválido"}})]
    (check "formulário de edição posta para o id" true (str/includes? html "action=\"/products/9\""))
    (check "valor de atributo escapado" true (str/includes? html "value=\"x&quot;y\""))
    (check "erro de campo exibido" true (str/includes? html "Preço inválido")))
  (check "página sem usuário não tem navegação" false
             (str/includes? (layout/page nil "x" "") "<nav>"))
  (let [html (layout/page {:name "Ana\"<script>" :role "admin"} "Produtos" "<h2>Catálogo</h2>")]
    (check "fallback escapa o nome do usuário" true
               (str/includes? html "Ana&quot;&lt;script&gt;"))
    (check "React usa arquivos estáticos locais" [true true]
               [(str/includes? html "src=\"/assets/app.js\"")
                (str/includes? html "href=\"/assets/app.css\"")])
    (check "conteúdo permanece disponível antes do React" true
               (str/includes? html "<main id=\"page-content\" tabindex=\"-1\"><h2>Catálogo</h2></main>"))))

(defn run-tests
  "Executa os testes de bakery.view.products."
  []
  (test-views))
