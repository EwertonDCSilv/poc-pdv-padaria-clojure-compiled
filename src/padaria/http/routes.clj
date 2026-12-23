;; padaria.http.routes — tabela de rotas com controle de acesso e handler raiz.
;;
;; Cada rota é [metodo padrao handler acesso], com acesso :publico, :logado ou
;; :admin. A sessão vem do cookie padaria_sessao (token em tabela). Formulários
;; HTML só enviam GET/POST; atualização, exclusão e logout usam POST. Contra
;; CSRF, além do cookie SameSite=Lax, todo POST de rota autenticada exige o
;; token da sessão (padaria.util.seguranca/csrf) no campo `_csrf` ou no header
;; X-CSRF-Token. As respostas de usuário logado devolvem o token no header
;; X-CSRF-Token, e os formulários POST do HTML recebem o campo oculto aqui,
;; depois do cache HTTP (o token nunca entra numa resposta cacheada).
;;
;; Cada requisição roteada é medida em padaria.observabilidade.metricas (rota, método, status
;; e duração), exposta em /metrics no formato do Prometheus.
(ns padaria.http.routes
  (:require [clojure.string :as str]
            [padaria.infra.cache :as cache]
            [padaria.controller.caixa :as caixa]
            [padaria.controller.encomendas :as encomendas]
            [padaria.controller.gestao :as gestao]
            [padaria.controller.lojas :as lojas]
            [padaria.controller.pedidos :as pedidos]
            [padaria.controller.produtos :as produtos]
            [padaria.controller.promocoes :as promocoes]
            [padaria.controller.usuarios :as usuarios]
            [padaria.db.migracoes :as migracoes]
            [padaria.db.postgres :as pg]
            [padaria.util.json :as json]
            [padaria.observabilidade.metricas :as metricas]
            [padaria.http.assets :as assets]
            [padaria.http.cache :as cache-http]
            [padaria.http.request :as request]
            [padaria.http.response :as resp]
            [padaria.http.router :as router]
            [padaria.model.usuario :as usuario]
            [padaria.repository.usuarios :as repo-usuarios]
            [padaria.util.seguranca :as seguranca]
            [padaria.view.produtos :as view])
  (:import (java.net URLEncoder)))

(defn- raiz [_req] (resp/redirecionar "/painel"))

(defn- saude
  "GET /health — liveness: 200 enquanto o processo atende HTTP, sem consultar
  o banco. Dependências ficam em /ready, para que uma queda do PostgreSQL não
  faça o orquestrador reiniciar um web que se recupera sozinho."
  [_req]
  (resp/texto 200 "ok\n"))

(def ^:private esquema-esperado migracoes/versao-atual)

(defn- pronto
  "GET /ready — prontidão para receber tráfego: banco respondendo e esquema
  na última migração. 200 ou 503, com a fila da outbox em JSON."
  [req]
  (let [db (:db req)
        banco (pg/saudavel? db)
        info (when banco
               (assoc (pg/consultar-um db "SELECT COUNT(*) AS outbox_pendentes FROM outbox WHERE enviado_em IS NULL" [])
                      :esquema (migracoes/versao-banco db)))
        ok (and banco (= esquema-esperado (:esquema info)))]
    {:status (if ok 200 503)
     :headers {:content-type "application/json; charset=utf-8" :cache-control "no-store"}
     :body (json/escrever {:status (if ok "pronto" "indisponivel") :banco (if banco "ok" "falha")
                           :esquema (:esquema info) :esquema_esperado esquema-esperado
                           :outbox_pendentes (:outbox_pendentes info)})}))

(def ^:private sql-medidores
  (str "SELECT (SELECT COUNT(*) FROM caixas WHERE fechado_em IS NULL) AS caixas,"
       " (SELECT COUNT(*) FROM vendas WHERE status = 'PAGA'"
       " AND (criado_em AT TIME ZONE 'America/Sao_Paulo')::date = (now() AT TIME ZONE 'America/Sao_Paulo')::date) AS vendas,"
       " (SELECT COUNT(*) FROM outbox WHERE enviado_em IS NULL) AS outbox,"
       " (SELECT COUNT(*) FROM pedidos WHERE status IN ('RECEBIDO', 'CONFIRMADO', 'DESPACHADO')) AS pedidos"))

(defn- metricas-texto
  "GET /metrics — exposição no formato texto do Prometheus. Os medidores do
  negócio são contagens (sem valores em reais)."
  [req]
  (let [db (:db req)
        banco (pg/saudavel? db)
        m (when banco (pg/consultar-um db sql-medidores []))]
    (resp/texto 200 (metricas/texto
                     (metricas/atual)
                     (concat [["padaria_banco_disponivel" "1 quando o PostgreSQL responde." (if banco 1 0)]]
                             (cache/medidores (:cache db))
                             (when m
                               [["padaria_caixas_abertos" "Caixas abertos em toda a rede." (:caixas m)]
                                ["padaria_vendas_pagas_hoje" "Vendas de balcão pagas hoje." (:vendas m)]
                                ["padaria_outbox_pendentes" "Mensagens da outbox ainda não entregues." (:outbox m)]
                                ["padaria_pedidos_em_andamento" "Pedidos do iFood ainda não entregues." (:pedidos m)]]))))))

(def rotas
  "Rotas na ordem de tentativa: literais antes de capturas no mesmo nível."
  [[:get [] raiz :publico]
   [:get ["assets" "app.js"] assets/javascript :publico]
   [:get ["assets" "app.css"] assets/css :publico]
   [:get ["health"] saude :publico]
   [:get ["ready"] pronto :publico]
   [:get ["metrics"] metricas-texto :publico]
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
   [:get ["caixa" "terminal"] caixa/terminais :logado]
   [:post ["caixa" "terminal"] caixa/escolher-terminal :logado]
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
   [:get ["lojas"] lojas/index :admin]
   [:post ["lojas"] lojas/criar :admin]
   [:post ["lojas" :id "terminais"] lojas/criar-terminal :admin]
   [:post ["terminais" :id "desativar"] lojas/desativar-terminal :admin]
   [:get ["promocoes"] promocoes/index :admin]
   [:post ["promocoes"] promocoes/criar :admin]
   [:post ["promocoes" :id "alternar"] promocoes/alternar :admin]
   [:get ["usuarios"] usuarios/index :admin]
   [:get ["usuarios" "novo"] usuarios/novo :admin]
   [:post ["usuarios"] usuarios/criar :admin]
   [:post ["usuarios" :id "excluir"] usuarios/excluir :admin]])

(defn- usuario-logado
  [req]
  (when-let [token (get-in req [:cookies usuarios/cookie-sessao])]
    (repo-usuarios/usuario-da-sessao (:db req) token)))

(defn- token-sessao [req]
  (get-in req [:cookies usuarios/cookie-sessao]))

(defn- csrf-valido? [req]
  (seguranca/csrf-confere? (token-sessao req)
                           (or (get-in req [:headers :x-csrf-token]) (get-in req [:form :_csrf]))))

(defn- com-csrf
  "Devolve o token no header e o injeta nos formulários POST do HTML."
  [req res]
  (if (and (:usuario req) (token-sessao req))
    (let [token (seguranca/csrf (token-sessao req))
          html? (str/starts-with? (str (get-in res [:headers :content-type])) "text/html")
          res (assoc-in res [:headers :x-csrf-token] token)]
      (if (and html? (string? (:body res)))
        (update res :body
                #(str/replace % #"(<form[^>]*method=\"post\"[^>]*>)"
                              (fn [[_ abertura]]
                                (str abertura "<input type=\"hidden\" name=\"_csrf\" value=\"" token "\">"))))
        res))
    res))

(defn url-login
  "Destino do redirecionamento para o login. Sem `proximo` quando a volta é o
  destino padrão (/painel); nos demais casos a barra fica legível
  (/login?proximo=/produtos/1), o que é válido numa query string."
  [uri]
  (if (contains? #{"/" "/painel"} uri)
    "/login"
    (str "/login?proximo=" (str/replace (URLEncoder/encode (str uri) "UTF-8") "%2F" "/"))))

(defn- despachar
  "Aplica a rota casada respeitando o controle de acesso e o token anti-CSRF."
  [req {:keys [params acesso] f :handler}]
  (case (usuario/autorizar acesso (:usuario req))
    :permitido (if (and (= :post (:method req)) (not= :publico acesso) (not (csrf-valido? req)))
                 (let [motivo "Token anti-CSRF ausente ou inválido. Recarregue a página e tente de novo."]
                   (resp/pagina req 403 "proibido" {:mensagem motivo} #(view/proibido (:usuario req) motivo)))
                 (cache-http/responder (assoc req :params params) f))
    :login (resp/redirecionar (url-login (:uri req)))
    :proibido (resp/pagina req 403 "proibido" {} #(view/proibido (:usuario req)))))

(defn- atender
  "Resposta da rota casada (ou 404) e o rótulo da rota para as métricas."
  [req]
  (if-let [casada (router/rotear rotas (:method req) (:uri req))]
    [(despachar req casada) (router/rotulo (:padrao casada))]
    [(resp/pagina req 404 "nao-encontrado" {} #(view/nao-encontrado (:usuario req))) "nao_encontrada"]))

(defn- api? [uri]
  (or (= uri "/api") (str/starts-with? uri "/api/")))

(defn handler
  "Handler HTTP da aplicação. `ctx`: {:db :eventos :config}. Mede cada
  requisição respondida (as que lançam viram 500 no servidor, sem métrica)."
  [ctx]
  (let [somente-api (= "true" (System/getenv "PADARIA_API_ONLY"))]
    (fn [req]
      (let [inicio (metricas/agora-us)
            req (request/enriquecer (merge req ctx))
            uri (:uri req)
            api (api? uri)
            req (if api
                  (-> req
                      (assoc :uri (if (= uri "/api") "/" (subs uri 4)))
                      (assoc-in [:headers :accept] "application/json"))
                  req)
            [res rota] (cond
                         (and somente-api (not api)
                              (not (contains? #{"/health" "/ready" "/metrics"} uri)))
                         [(resp/pagina (assoc-in req [:headers :accept] "application/json")
                                       404 "nao-encontrado" {} nil) "nao_encontrada"]
                         (:json-invalido? req)
                         [(resp/pagina (assoc-in req [:headers :accept] "application/json")
                                       400 "requisicao-invalida" {:mensagem "Corpo JSON inválido."} nil)
                          "requisicao_invalida"]
                         :else (let [req (assoc req :usuario (usuario-logado req))
                                     [res rota] (atender req)]
                                 [(com-csrf req res) rota]))
            destino (get-in res [:headers :location])
            res (if (and api destino (str/starts-with? destino "/"))
                  (assoc-in res [:headers :location] (str "/api" destino))
                  res)]
        (metricas/observar! rota (name (:method req)) (:status res) (- (metricas/agora-us) inicio))
        res))))
