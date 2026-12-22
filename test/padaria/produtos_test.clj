;; padaria.produtos-test — model e views de produtos.
(ns padaria.produtos-test
  (:require [clojure.string :as str]
            [padaria.formato :as formato]
            [padaria.model.produto :as produto]
            [padaria.teste :refer [verificar]]
            [padaria.view.layout :as layout]
            [padaria.view.produtos :as view]))

(def ^:private admin {:id 1 :nome "Ana" :papel "admin"})
(def ^:private atendente {:id 2 :nome "Bia" :papel "atendente"})

(defn- testar-validacao []
  (verificar "produto válido normaliza preço e estoque"
             {:produto {:nome "Pão de queijo" :categoria "Salgados" :preco "4.50" :estoque 60 :estoque_minimo 10}}
             (produto/validar {:nome "  Pão de queijo " :categoria "Salgados"
                               :preco "4,50" :estoque "60"}))
  (verificar "preço inteiro é aceito" "10"
             (get-in (produto/validar {:nome "x" :categoria "Bolos" :preco "10" :estoque "0"})
                     [:produto :preco]))
  (verificar "campos inválidos geram um erro por campo"
             #{:nome :categoria :preco :estoque}
             (into #{} (keys (:erros (produto/validar {:nome " " :categoria "Pizza"
                                                       :preco "1,234" :estoque "-1"})))))
  (verificar "formulário inválido devolve os campos para reexibir" "Pizza"
             (get-in (produto/validar {:categoria "Pizza"}) [:campos :categoria]))
  (verificar "estoque mínimo informado e inválido" [3 true]
             [(get-in (produto/validar {:nome "x" :categoria "Bolos" :preco "1" :estoque "0" :estoque_minimo "3"}) [:produto :estoque_minimo])
              (contains? (:erros (produto/validar {:nome "x" :categoria "Bolos" :preco "1" :estoque "0" :estoque_minimo "-1"})) :estoque_minimo)])
  (verificar "nome acima de 120 caracteres é rejeitado" true
             (contains? (:erros (produto/validar {:nome (str/join "" (repeat 121 "a"))
                                                  :categoria "Doces" :preco "1" :estoque "1"}))
                        :nome)))

(defn- testar-exibicao []
  (verificar "estoque baixo abaixo de 10" [true false]
             [(produto/estoque-baixo? {:estoque 9}) (produto/estoque-baixo? {:estoque 10})])
  (verificar "produto do banco vira campos de formulário"
             {:nome "Sonho" :categoria "Doces" :preco "7,00" :estoque "25" :estoque_minimo "10"}
             (produto/para-formulario {:id 3 :nome "Sonho" :categoria "Doces"
                                       :preco "7.00" :estoque 25})))

(defn- testar-formato []
  ;; NumberFormat pt-BR separa símbolo e valor com espaço não separável (U+00A0).
  (verificar "moeda pt-BR via NumberFormat" "R$ 1.234,50"
             (str/replace (formato/moeda "1234.5") " " " "))
  (verificar "data ISO em UTC vira horário de São Paulo" "09/12/2026 15:00"
             (formato/data-hora "2026-12-09T18:00:00Z"))
  (verificar "agora-iso tem offset de São Paulo" true
             (boolean (re-matches #"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}-03:00" (formato/agora-iso)))))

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
  "Executa os casos de produtos."
  []
  (testar-validacao)
  (testar-exibicao)
  (testar-formato)
  (testar-views))
