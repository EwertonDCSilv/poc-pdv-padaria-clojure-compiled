;; Arquivos estáticos locais; só os caminhos declarados nas rotas são expostos.
(ns padaria.http.assets)

(defn- arquivo [nome tipo]
  {:status 200
   :headers {:content-type tipo :cache-control "no-cache"}
   :body (slurp (str "frontend/dist/" nome))})

(defn javascript [_req]
  (arquivo "app.js" "text/javascript; charset=utf-8"))

(defn css [_req]
  (arquivo "app.css" "text/css; charset=utf-8"))
