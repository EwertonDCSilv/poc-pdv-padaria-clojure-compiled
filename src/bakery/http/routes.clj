;; bakery.http.routes — API JSON: tabela de rotas, controle de acesso e
;; handler raiz.
;;
;; O servidor só fala JSON, sob /api (o nginx do frontend repassa /api/ para
;; cá). Fora de /api ficam apenas /health, /ready e /metrics. Telas, rótulos e
;; navegação são do frontend React: a API responde recursos e códigos HTTP
;; (201 criado, 204 sem corpo, 401 sem sessão, 403 sem permissão, 404, 409
;; conflito de estado, 422 erros de campo) e nunca redireciona.
;;
;; Cada rota é [metodo padrao handler acesso], com acesso :public, :logged ou
;; :admin. A sessão vem do cookie bakery_session (token em tabela). Contra
;; CSRF, além do cookie SameSite=Lax, toda requisição autenticada que muda
;; estado (POST, PUT, PATCH, DELETE) exige o token da sessão
;; (bakery.util.security/csrf) no header X-CSRF-Token. O token sai em
;; GET/POST /api/session e no header X-CSRF-Token de toda resposta de usuário
;; logado, depois do cache HTTP (nunca entra numa resposta cacheada).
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
            [bakery.controller.session :as session]
            [bakery.controller.users :as users]
            [bakery.db.migrations :as migrations]
            [bakery.db.postgres :as pg]
            [bakery.util.json :as json]
            [bakery.observability.metrics :as metrics]
            [bakery.http.cache :as cache-http]
            [bakery.http.request :as request]
            [bakery.http.response :as resp]
            [bakery.http.router :as router]
            [bakery.model.user :as user]
            [bakery.repository.users :as repo-users]
            [bakery.util.security :as security]))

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
  "Rotas da API (sem o prefixo /api) e de operação, na ordem de tentativa:
  literais antes de capturas no mesmo nível."
  [[:get ["health"] health :public]
   [:get ["ready"] ready :public]
   [:get ["metrics"] metrics-text :public]
   ;; sessão e conta
   [:get ["session"] session/show :public]
   [:post ["session"] session/create :public]
   [:delete ["session"] session/destroy :logged]
   [:put ["session" "terminal"] session/choose-terminal :logged]
   [:put ["account" "password"] management/change-password :logged]
   [:get ["options"] management/options :logged]
   [:get ["dashboard"] management/dashboard :logged]
   ;; caixa (PDV) do terminal da sessão
   [:get ["terminals"] register/terminals :logged]
   [:get ["register"] register/show :logged]
   [:post ["register"] register/open :logged]
   [:post ["register" "sales"] register/sell :logged]
   [:post ["register" "movements"] register/post :logged]
   [:get ["register" "closing"] register/closing :logged]
   [:post ["register" "closing"] register/close :logged]
   [:get ["registers" :id] register/summary :logged]
   [:get ["sales" :id] register/show-sale :logged]
   [:post ["sales" :id "pix-confirmation"] register/confirm-pix :logged]
   [:post ["sales" :id "cancellation"] register/cancel :logged]
   ;; encomendas
   [:get ["preorders"] preorders/index :logged]
   [:post ["preorders"] preorders/create :logged]
   [:get ["preorders" :id] preorders/show :logged]
   [:post ["preorders" :id "transitions"] preorders/change-status :logged]
   ;; gestão
   [:get ["reports"] management/reports :admin]
   [:get ["reports" "sales.csv"] management/sales-csv :admin]
   [:post ["reports" "summary"] management/send-summary :admin]
   [:get ["audit"] management/audit :admin]
   ;; produtos e estoque
   [:get ["products"] products/index :logged]
   [:post ["products"] products/create :logged]
   [:get ["products" :id] products/show :logged]
   [:put ["products" :id] products/update :logged]
   [:delete ["products" :id] products/delete :admin]
   [:post ["products" :id "movements"] products/move :logged]
   ;; pedidos do iFood
   [:get ["orders"] orders/index :logged]
   [:post ["orders" "simulations"] orders/simulate :logged]
   [:get ["orders" :id] orders/show :logged]
   [:post ["orders" :id "transitions"] orders/change-status :logged]
   ;; lojas, terminais, promoções e usuários (admin)
   [:get ["stores"] stores/index :admin]
   [:post ["stores"] stores/create :admin]
   [:post ["stores" :id "terminals"] stores/create-terminal :admin]
   [:delete ["terminals" :id] stores/deactivate-terminal :admin]
   [:get ["promotions"] promotions/index :admin]
   [:post ["promotions"] promotions/create :admin]
   [:put ["promotions" :id "active"] promotions/activate :admin]
   [:get ["users"] users/index :admin]
   [:post ["users"] users/create :admin]
   [:delete ["users" :id] users/delete :admin]])

(defn- logged-user
  [req]
  (when-let [token (session/token req)]
    (repo-users/session-user (:db req) token)))

(def ^:private changes-state #{:post :put :patch :delete})

(defn- valid-csrf? [req]
  (security/csrf-matches? (session/token req) (get-in req [:headers :x-csrf-token])))

(defn- with-csrf
  "Devolve o token anti-CSRF da sessão no header X-CSRF-Token."
  [req res]
  (if (and (:user req) (session/token req))
    (assoc-in res [:headers :x-csrf-token] (security/csrf (session/token req)))
    res))

(defn- dispatch
  "Aplica a rota casada respeitando o controle de acesso e o token anti-CSRF."
  [req {:keys [params access] f :handler}]
  (case (user/authorize access (:user req))
    :allowed (if (and (contains? changes-state (:method req)) (not= :public access) (not (valid-csrf? req)))
               (resp/error 403 "csrf" "Token anti-CSRF ausente ou inválido. Recarregue a página e tente de novo.")
               (cache-http/respond (assoc req :params params) f))
    :login (resp/error 401 "unauthenticated" "Entre com seu e-mail e senha.")
    :forbidden (resp/error 403 "forbidden" "Esta ação exige o papel de administrador.")))

(defn- serve
  "Resposta da rota casada (ou 404) e o rótulo da rota para as métricas."
  [req]
  (if-let [matched (router/route routes (:method req) (:uri req))]
    [(dispatch req matched) (router/label (:default matched))]
    [(resp/error 404 "not-found" "Rota inexistente.") "not_found"]))

(def ^:private operations #{"/health" "/ready" "/metrics"})

(defn api-path
  "Caminho da rota para `uri`: sem o prefixo /api, ou o próprio caminho de
  operação (/health, /ready, /metrics). nil para qualquer outro caminho."
  [uri]
  (cond
    (= uri "/api") "/"
    (str/starts-with? uri "/api/") (subs uri 4)
    (contains? operations uri) uri
    :else nil))

(defn handler
  "Handler HTTP da aplicação. `ctx`: {:db :events :config}. Mede cada
  requisição respondida (as que lançam viram 500 no servidor, sem métrica)."
  [ctx]
  (fn [req]
    (let [start (metrics/now-us)
          req (request/enrich (merge req ctx))
          path (api-path (:uri req))
          [res route] (cond
                        (nil? path) [(resp/error 404 "not-found" "Rota inexistente.") "not_found"]
                        (:invalid-json? req) [(resp/error 400 "invalid-json" "Corpo JSON inválido.") "invalid_request"]
                        :else (let [req (assoc req :uri path :user (logged-user req))
                                    [res route] (serve req)]
                                [(with-csrf req res) route]))]
      (metrics/observe! route (name (:method req)) (:status res) (- (metrics/now-us) start))
      res)))
