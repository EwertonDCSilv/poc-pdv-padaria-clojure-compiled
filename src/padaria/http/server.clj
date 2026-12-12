;; padaria.http.server — laço do servidor HTTP nativo do compilador.
;;
;; Usa diretamente as primitivas do runtime (http-server-open/accept/respond/
;; close), sem o conector Pedestal. O handler é síncrono e single-thread.
;; O runtime v0.0.4 multiplexa os sockets e mantém conexões HTTP/1.1 abertas,
;; salvo Connection: close, HTTP/1.0, erro de protocolo ou limite do runtime.
;; Escuta apenas em 127.0.0.1. SIGINT/SIGTERM fazem o accept devolver nil.
(ns padaria.http.server
  (:require [padaria.http.request :as request]
            [padaria.http.response :as resp]
            [padaria.json :as json]
            [padaria.metricas :as metricas]
            [padaria.trace :as trace])
  (:import (java.time Instant)))

(defn- log
  [evento campos]
  (println (json/escrever (assoc campos :timestamp (str (Instant/now))
                                 :servico "padaria-web" :evento evento)))
  (flush))

(defn- falha-de-leitura
  "Trata um erro lançado pelo accept. Ociosidade (accept-timeout) apenas volta
  ao laço; requisição malformada recebe 400 na mesma conexão."
  [srv e]
  (when-not (= :accept-timeout (:kind e))
    (log "http.rejeitada" {:status 400 :tipo (:kind e)})
    (http-server-respond srv (resp/texto 400 "Requisição inválida\n")))
  :continuar)

(defn- atender
  "Executa `handler` sobre `req`; qualquer exceção vira 500."
  [handler req]
  (try
    (handler req)
    (catch Throwable e
      (log "http.erro" {:trace_id (:trace-id req) :status 500})
      (if (or (= "true" (System/getenv "PADARIA_API_ONLY"))
              (re-find #"^/api(/|\?|$)" (:path req)))
        (resp/pagina (assoc-in req [:headers :accept] "application/json") 500 "erro"
                     {:mensagem "Erro interno no servidor."} nil)
        (resp/html 500 "<h1>500</h1><p>Erro interno no servidor.</p>")))))

(defn- servir-um!
  "Aceita e responde uma requisição. Devolve :parar quando o servidor deve
  encerrar (sinal), senão :continuar."
  [srv handler]
  (let [req (try
              (http-server-accept srv)
              (catch Throwable e (falha-de-leitura srv e)))]
    (cond
      (nil? req) :parar
      (= :continuar req) :continuar
      :else (trace/http req
              (fn [id span]
                (let [inicio (metricas/agora-us)
                      res (atender handler (assoc req :trace-id id))
                      [caminho _] (request/separar-caminho (:path req))]
                  (trace/resposta! span (:status res))
                  (log "http.resposta" {:trace_id id :metodo (name (:method req))
                                        :caminho caminho :status (:status res)
                                        :duracao_us (max 0 (- (metricas/agora-us) inicio))})
                  (http-server-respond srv (assoc-in res [:headers :x-trace-id] id))
                  :continuar))))))

(defn iniciar!
  "Abre o listener em 127.0.0.1:`porta` e atende requisições com `handler`
  até receber SIGINT/SIGTERM. Fecha o listener ao sair."
  [porta handler]
  (let [srv (http-server-open porta)]
    (log "http.iniciado" {:porta (http-server-port srv)})
    (loop []
      (when (= :continuar (servir-um! srv handler))
        (recur)))
    (http-server-close srv)
    (log "http.encerrado" {})))
