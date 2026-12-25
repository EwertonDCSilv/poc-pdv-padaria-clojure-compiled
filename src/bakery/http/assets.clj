;; Arquivos estáticos locais; só os caminhos declarados nas rotas são expostos.
(ns bakery.http.assets)

(defn- file [name kind]
  {:status 200
   :headers {:content-type kind :cache-control "no-cache"}
   :body (slurp (str "frontend/dist/" name))})

(defn javascript [_req]
  (file "app.js" "text/javascript; charset=utf-8"))

(defn css [_req]
  (file "app.css" "text/css; charset=utf-8"))
