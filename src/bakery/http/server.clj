;; bakery.http.server — laço do servidor HTTP nativo do compilador.
;;
;; Usa diretamente as primitivas do runtime (http-server-open/accept/respond/
;; close), sem o conector Pedestal. O handler é síncrono e single-thread.
;; O runtime v0.0.4 multiplexa os sockets e mantém conexões HTTP/1.1 abertas,
;; salvo Connection: close, HTTP/1.0, erro de protocolo ou limite do runtime.
;; Escuta apenas em 127.0.0.1. SIGINT/SIGTERM fazem o accept devolver nil.
(ns bakery.http.server
  (:require [bakery.http.request :as request]
            [bakery.http.response :as resp]
            [bakery.observability.log :as plog]
            [bakery.observability.metrics :as metrics]
            [bakery.observability.trace :as trace]))

(defn- log
  [event fields]
  (plog/emit! "bakery-web" event fields))

(defn- read-failure
  "Trata um erro lançado pelo accept. Ociosidade (accept-timeout) apenas volta
  ao laço; requisição malformada recebe 400 na mesma conexão."
  [srv e]
  (when-not (= :accept-timeout (:kind e))
    (log "http.rejected" {:status 400 :kind (:kind e)})
    (http-server-respond srv (resp/text 400 "Requisição inválida\n")))
  :continue)

(defn- serve
  "Executa `handler` sobre `req`; qualquer exceção vira 500."
  [handler req]
  (try
    (handler req)
    (catch Throwable e
      (log "http.error" {:trace_id (:trace-id req) :status 500})
      (if (or (= "true" (System/getenv "BAKERY_API_ONLY"))
              (re-find #"^/api(/|\?|$)" (:path req)))
        (resp/page (assoc-in req [:headers :accept] "application/json") 500 "error"
                     {:message "Erro interno no servidor."} nil)
        (resp/html 500 "<h1>500</h1><p>Erro interno no servidor.</p>")))))

(defn- serve-one!
  "Aceita e responde uma requisição. Devolve :stop quando o servidor deve
  encerrar (sinal), senão :continue."
  [srv handler]
  (let [req (try
              (http-server-accept srv)
              (catch Throwable e (read-failure srv e)))]
    (cond
      (nil? req) :stop
      (= :continue req) :continue
      :else (trace/http req
              (fn [id span]
                (let [start (metrics/now-us)
                      res (serve handler (assoc req :trace-id id))
                      [path _] (request/split-path (:path req))]
                  (trace/response! span (:status res))
                  (log "http.response" {:trace_id id :method (name (:method req))
                                        :path path :status (:status res)
                                        :duration_us (max 0 (- (metrics/now-us) start))})
                  (http-server-respond srv (assoc-in res [:headers :x-trace-id] id))
                  :continue))))))

(defn start!
  "Abre o listener em 127.0.0.1:`port` e atende requisições com `handler`
  até receber SIGINT/SIGTERM. Fecha o listener ao sair."
  [port handler]
  (let [srv (http-server-open port)]
    (log "http.started" {:port (http-server-port srv)})
    (loop []
      (when (= :continue (serve-one! srv handler))
        (recur)))
    (http-server-close srv)
    (log "http.finished" {})))
