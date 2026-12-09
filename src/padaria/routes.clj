;; padaria.routes — tabela de rotas com controle de acesso e handler raiz.
;;
;; Cada rota é [metodo padrao handler acesso], com acesso :publico, :logado ou
;; :admin. A sessão vem do cookie padaria_sessao (token em tabela). Formulários
;; HTML só enviam GET/POST; atualização, exclusão e logout usam POST. O cookie
;; SameSite=Lax é a defesa contra CSRF (não há token anti-CSRF).
(ns padaria.routes
  (:require [padaria.controller.caixa :as caixa]
            [padaria.controller.encomendas :as encomendas]
            [padaria.controller.gestao :as gestao]
            [padaria.controller.pedidos :as pedidos]
            [padaria.controller.produtos :as produtos]
            [padaria.controller.usuarios :as usuarios]
            [padaria.db.postgres :as pg]
            [padaria.http.assets :as assets]
            [padaria.http.request :as request]
            [padaria.http.response :as resp]
            [padaria.http.router :as router]
            [padaria.model.usuario :as usuario]
            [padaria.repository.usuarios :as repo-usuarios]
            [padaria.view.produtos :as view])
  (:import (java.net URLEncoder)))

(defn- raiz [_req] (resp/redirecionar "/painel"))

(defn- saude
  "GET /health — 200 quando o banco responde, 503 caso contrário."
  [req]
  (if (pg/saudavel? (:db req))
    (resp/texto 200 "ok\n")
    (resp/texto 503 "banco indisponível\n")))

(def rotas
  "Rotas na ordem de tentativa: literais antes de capturas no mesmo nível."
  [[:get [] raiz :publico]
   [:get ["assets" "app.js"] assets/javascript :publico]
   [:get ["assets" "app.css"] assets/css :publico]
   [:get ["health"] saude :publico]
   [:get ["login"] usuarios/login-form :publico]
   [:post ["login"] usuarios/login :publico]
   [:post ["logout"] usuarios/logout :publico]
   [:get ["painel"] gestao/painel :logado]
   [:get ["conta"] gestao/conta :logado]
   [:post ["conta" "senha"] gestao/trocar-senha :logado]
   [:get ["caixa"] caixa/index :logado]
   [:post ["caixa" "abrir"] caixa/abrir :logado]
   [:post ["caixa" "vendas"] caixa/vender :logado]
   [:get ["caixa" "vendas" :id] caixa/mostrar-venda :logado]
   [:post ["caixa" "vendas" :id "pix"] caixa/confirmar-pix :logado]
   [:post ["caixa" "vendas" :id "cancelar"] caixa/cancelar :logado]
   [:post ["caixa" "movimentos"] caixa/lancar :logado]
   [:get ["caixa" "fechamento"] caixa/fechamento :logado]
   [:post ["caixa" "fechar"] caixa/fechar :logado]
   [:get ["caixa" :id] caixa/resumo :logado]
   [:get ["encomendas"] encomendas/index :logado]
   [:get ["encomendas" "nova"] encomendas/nova :logado]
   [:post ["encomendas"] encomendas/criar :logado]
   [:get ["encomendas" :id] encomendas/mostrar :logado]
   [:post ["encomendas" :id "status"] encomendas/mudar-status :logado]
   [:get ["relatorios"] gestao/relatorios :admin]
   [:get ["relatorios" "vendas.csv"] gestao/vendas-csv :admin]
   [:post ["relatorios" "resumo"] gestao/enviar-resumo :admin]
   [:get ["auditoria"] gestao/auditoria :admin]
   [:get ["produtos"] produtos/index :logado]
   [:get ["produtos" "novo"] produtos/novo :logado]
   [:post ["produtos"] produtos/criar :logado]
   [:get ["produtos" :id] produtos/mostrar :logado]
   [:get ["produtos" :id "editar"] produtos/editar :logado]
   [:post ["produtos" :id] produtos/atualizar :logado]
   [:post ["produtos" :id "excluir"] produtos/excluir :admin]
   [:post ["produtos" :id "estoque"] produtos/movimentar :logado]
   [:get ["pedidos"] pedidos/index :logado]
   [:post ["pedidos" "simular"] pedidos/simular :logado]
   [:get ["pedidos" :id] pedidos/mostrar :logado]
   [:post ["pedidos" :id "status"] pedidos/mudar-status :logado]
   [:get ["usuarios"] usuarios/index :admin]
   [:get ["usuarios" "novo"] usuarios/novo :admin]
   [:post ["usuarios"] usuarios/criar :admin]
   [:post ["usuarios" :id "excluir"] usuarios/excluir :admin]])

(defn- usuario-logado
  [req]
  (when-let [token (get-in req [:cookies usuarios/cookie-sessao])]
    (repo-usuarios/usuario-da-sessao (:db req) token)))

(defn- despachar
  "Aplica a rota casada respeitando o controle de acesso."
  [req {:keys [params acesso] f :handler}]
  (case (usuario/autorizar acesso (:usuario req))
    :permitido (f (assoc req :params params))
    :login (resp/redirecionar (str "/login?proximo=" (URLEncoder/encode (str (:uri req)) "UTF-8")))
    :proibido (resp/pagina req 403 "proibido" {} #(view/proibido (:usuario req)))))

(defn handler
  "Handler HTTP da aplicação. `ctx`: {:db :eventos :config}."
  [ctx]
  (fn [req]
    (let [req (request/enriquecer (merge req ctx))
          req (assoc req :usuario (usuario-logado req))]
      (if-let [casada (router/rotear rotas (:method req) (:uri req))]
        (despachar req casada)
        (resp/pagina req 404 "nao-encontrado" {} #(view/nao-encontrado (:usuario req)))))))
