;; bakery.http.routes — tabela de rotas com controle de acesso e handler raiz.
;;
;; Cada rota é [metodo padrao handler acesso], com acesso :public, :logged ou
;; :admin. A sessão vem do cookie bakery_session (token em tabela). Formulários
;; HTML só enviam GET/POST; atualização, exclusão e logout usam POST. Contra
;; CSRF, além do cookie SameSite=Lax, todo POST de rota autenticada exige o
;; token da sessão (bakery.util.security/csrf) no campo `_csrf` ou no header
;; X-CSRF-Token. As respostas de usuário logado devolvem o token no header
;; X-CSRF-Token, e os formulários POST do HTML recebem o campo oculto aqui,
;; depois do cache HTTP (o token nunca entra numa resposta cacheada).
;;
;; Cada requisição roteada é medida em bakery.observability.metrics (rota, método, status
;; e duração), exposta em /metrics no formato do Prometheus.
(ns bakery.http.routes
  (:require [clojure.string :as str]
            [bakery.infra.cache :as cache]
            [bakery.controller.register :as register]
            [bakery.controller.preorders :as preorders]
            [bakery.controller.management :as management]
            [bakery.controller.stores :as stores]
            [bakery.controller.orders :as orders]
            [bakery.controller.products :as products]
            [bakery.controller.promotions :as promotions]
            [bakery.controller.users :as users]
            [bakery.db.migrations :as migrations]
            [bakery.db.postgres :as pg]
            [bakery.util.json :as json]
            [bakery.observability.metrics :as metrics]
            [bakery.http.assets :as assets]
            [bakery.http.cache :as cache-http]
            [bakery.http.request :as request]
            [bakery.http.response :as resp]
            [bakery.http.router :as router]
            [bakery.model.user :as user]
            [bakery.repository.users :as repo-users]
            [bakery.util.security :as security]
            [bakery.view.products :as view])
  (:import (java.net URLEncoder)))

(defn- root [_req] (resp/redirect "/dashboard"))

(defn- health
  "GET /health — liveness: 200 enquanto o processo atende HTTP, sem consultar
  o banco. Dependências ficam em /ready, para que uma queda do PostgreSQL não
  faça o orquestrador reiniciar um web que se recupera sozinho."
  [_req]
  (resp/text 200 "ok\n"))

(def ^:private expected-schema migrations/current-version)

(defn- ready
  "GET /ready — prontidão para receber tráfego: banco respondendo e esquema
  na última migração. 200 ou 503, com a fila da outbox em JSON."
  [req]
  (let [db (:db req)
        database (pg/healthy? db)
        info (when database
               (assoc (pg/query-one db "SELECT COUNT(*) AS pending_outbox FROM outbox WHERE sent_at IS NULL" [])
                      :schema (migrations/db-version db)))
        ok (and database (= expected-schema (:schema info)))]
    {:status (if ok 200 503)
     :headers {:content-type "application/json; charset=utf-8" :cache-control "no-store"}
     :body (json/write {:status (if ok "ready" "unavailable") :database (if database "ok" "failure")
                           :schema (:schema info) :expected_schema expected-schema
                           :pending_outbox (:pending_outbox info)})}))

(def ^:private sql-gauges
  (str "SELECT (SELECT COUNT(*) FROM registers WHERE closed_at IS NULL) AS registers,"
       " (SELECT COUNT(*) FROM sales WHERE status = 'PAID'"
       " AND (created_at AT TIME ZONE 'America/Sao_Paulo')::date = (now() AT TIME ZONE 'America/Sao_Paulo')::date) AS sales,"
       " (SELECT COUNT(*) FROM outbox WHERE sent_at IS NULL) AS outbox,"
       " (SELECT COUNT(*) FROM orders WHERE status IN ('RECEIVED', 'CONFIRMED', 'DISPATCHED')) AS orders"))

(defn- metrics-text
  "GET /metrics — exposição no formato texto do Prometheus. Os medidores do
  negócio são contagens (sem valores em reais)."
  [req]
  (let [db (:db req)
        database (pg/healthy? db)
        m (when database (pg/query-one db sql-gauges []))]
    (resp/text 200 (metrics/text
                     (metrics/current)
                     (concat [["bakery_database_available" "1 quando o PostgreSQL responde." (if database 1 0)]]
                             (cache/gauges (:cache db))
                             (when m
                               [["bakery_open_registers" "Caixas abertos em toda a rede." (:registers m)]
                                ["bakery_paid_sales_today" "Vendas de balcão pagas hoje." (:sales m)]
                                ["bakery_outbox_pending" "Mensagens da outbox ainda não entregues." (:outbox m)]
                                ["bakery_orders_in_progress" "Pedidos do iFood ainda não entregues." (:orders m)]]))))))

(def routes
  "Rotas na ordem de tentativa: literais antes de capturas no mesmo nível."
  [[:get [] root :public]
   [:get ["assets" "app.js"] assets/javascript :public]
   [:get ["assets" "app.css"] assets/css :public]
   [:get ["health"] health :public]
   [:get ["ready"] ready :public]
   [:get ["metrics"] metrics-text :public]
   [:get ["login"] users/login-form :public]
   [:post ["login"] users/login :public]
   [:post ["logout"] users/logout :public]
   [:get ["dashboard"] management/dashboard :logged]
   [:get ["account"] management/account :logged]
   [:post ["account" "password"] management/change-password :logged]
   [:get ["register"] register/index :logged]
   [:post ["register" "open"] register/open :logged]
   [:post ["register" "sales"] register/sell :logged]
   [:get ["register" "sales" :id] register/show-sale :logged]
   [:post ["register" "sales" :id "pix"] register/confirm-pix :logged]
   [:post ["register" "sales" :id "cancel"] register/cancel :logged]
   [:post ["register" "movements"] register/post :logged]
   [:get ["register" "closing"] register/closing :logged]
   [:get ["register" "terminal"] register/terminals :logged]
   [:post ["register" "terminal"] register/choose-terminal :logged]
   [:post ["register" "close"] register/close :logged]
   [:get ["register" :id] register/summary :logged]
   [:get ["preorders"] preorders/index :logged]
   [:get ["preorders" "new"] preorders/new :logged]
   [:post ["preorders"] preorders/create :logged]
   [:get ["preorders" :id] preorders/show :logged]
   [:post ["preorders" :id "status"] preorders/change-status :logged]
   [:get ["reports"] management/reports :admin]
   [:get ["reports" "sales.csv"] management/sales-csv :admin]
   [:post ["reports" "summary"] management/send-summary :admin]
   [:get ["audit"] management/audit :admin]
   [:get ["products"] products/index :logged]
   [:get ["products" "new"] products/new :logged]
   [:post ["products"] products/create :logged]
   [:get ["products" :id] products/show :logged]
   [:get ["products" :id "edit"] products/edit :logged]
   [:post ["products" :id] products/update :logged]
   [:post ["products" :id "delete"] products/delete :admin]
   [:post ["products" :id "stock"] products/move :logged]
   [:get ["orders"] orders/index :logged]
   [:post ["orders" "simulate"] orders/simulate :logged]
   [:get ["orders" :id] orders/show :logged]
   [:post ["orders" :id "status"] orders/change-status :logged]
   [:get ["stores"] stores/index :admin]
   [:post ["stores"] stores/create :admin]
   [:post ["stores" :id "terminals"] stores/create-terminal :admin]
   [:post ["terminals" :id "deactivate"] stores/deactivate-terminal :admin]
   [:get ["promotions"] promotions/index :admin]
   [:post ["promotions"] promotions/create :admin]
   [:post ["promotions" :id "toggle"] promotions/toggle :admin]
   [:get ["users"] users/index :admin]
   [:get ["users" "new"] users/new :admin]
   [:post ["users"] users/create :admin]
   [:post ["users" :id "delete"] users/delete :admin]])

(defn- logged-user
  [req]
  (when-let [token (get-in req [:cookies users/session-cookie])]
    (repo-users/session-user (:db req) token)))

(defn- session-token [req]
  (get-in req [:cookies users/session-cookie]))

(defn- valid-csrf? [req]
  (security/csrf-matches? (session-token req)
                           (or (get-in req [:headers :x-csrf-token]) (get-in req [:form :_csrf]))))

(defn- with-csrf
  "Devolve o token no header e o injeta nos formulários POST do HTML."
  [req res]
  (if (and (:user req) (session-token req))
    (let [token (security/csrf (session-token req))
          html? (str/starts-with? (str (get-in res [:headers :content-type])) "text/html")
          res (assoc-in res [:headers :x-csrf-token] token)]
      (if (and html? (string? (:body res)))
        (update res :body
                #(str/replace % #"(<form[^>]*method=\"post\"[^>]*>)"
                              (fn [[_ opening]]
                                (str opening "<input type=\"hidden\" name=\"_csrf\" value=\"" token "\">"))))
        res))
    res))

(defn url-login
  "Destino do redirecionamento para o login. Sem `next` quando a volta é o
  destino padrão (/dashboard); nos demais casos a barra fica legível
  (/login?proximo=/products/1), o que é válido numa query string."
  [uri]
  (if (contains? #{"/" "/dashboard"} uri)
    "/login"
    (str "/login?next=" (str/replace (URLEncoder/encode (str uri) "UTF-8") "%2F" "/"))))

(defn- dispatch
  "Aplica a rota casada respeitando o controle de acesso e o token anti-CSRF."
  [req {:keys [params access] f :handler}]
  (case (user/authorize access (:user req))
    :allowed (if (and (= :post (:method req)) (not= :public access) (not (valid-csrf? req)))
                 (let [reason "Token anti-CSRF ausente ou inválido. Recarregue a página e tente de novo."]
                   (resp/page req 403 "forbidden" {:message reason} #(view/forbidden (:user req) reason)))
                 (cache-http/respond (assoc req :params params) f))
    :login (resp/redirect (url-login (:uri req)))
    :forbidden (resp/page req 403 "forbidden" {} #(view/forbidden (:user req)))))

(defn- serve
  "Resposta da rota casada (ou 404) e o rótulo da rota para as métricas."
  [req]
  (if-let [matched (router/route routes (:method req) (:uri req))]
    [(dispatch req matched) (router/label (:default matched))]
    [(resp/page req 404 "not-found" {} #(view/not-found (:user req))) "not_found"]))

(defn- api? [uri]
  (or (= uri "/api") (str/starts-with? uri "/api/")))

(defn handler
  "Handler HTTP da aplicação. `ctx`: {:db :events :config}. Mede cada
  requisição respondida (as que lançam viram 500 no servidor, sem métrica)."
  [ctx]
  (let [api-only (= "true" (System/getenv "BAKERY_API_ONLY"))]
    (fn [req]
      (let [start (metrics/now-us)
            req (request/enrich (merge req ctx))
            uri (:uri req)
            api (api? uri)
            req (if api
                  (-> req
                      (assoc :uri (if (= uri "/api") "/" (subs uri 4)))
                      (assoc-in [:headers :accept] "application/json"))
                  req)
            [res route] (cond
                         (and api-only (not api)
                              (not (contains? #{"/health" "/ready" "/metrics"} uri)))
                         [(resp/page (assoc-in req [:headers :accept] "application/json")
                                       404 "not-found" {} nil) "not_found"]
                         (:invalid-json? req)
                         [(resp/page (assoc-in req [:headers :accept] "application/json")
                                       400 "invalid-request" {:message "Corpo JSON inválido."} nil)
                          "invalid_request"]
                         :else (let [req (assoc req :user (logged-user req))
                                     [res route] (serve req)]
                                 [(with-csrf req res) route]))
            destination (get-in res [:headers :location])
            res (if (and api destination (str/starts-with? destination "/"))
                  (assoc-in res [:headers :location] (str "/api" destination))
                  res)]
        (metrics/observe! route (name (:method req)) (:status res) (- (metrics/now-us) start))
        res))))
