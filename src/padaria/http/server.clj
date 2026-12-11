;; padaria.http.server — laço do servidor HTTP nativo do compilador.
;;
;; Usa diretamente as primitivas do runtime (http-server-open/accept/respond/
;; close), sem o conector Pedestal. O handler é síncrono e single-thread.
;; O runtime v0.0.4 multiplexa os sockets e mantém conexões HTTP/1.1 abertas,
;; salvo Connection: close, HTTP/1.0, erro de protocolo ou limite do runtime.
;; Escuta apenas em 127.0.0.1. SIGINT/SIGTERM fazem o accept devolver nil.
(ns padaria.http.server
  (:require [clojure.string :as str]
            [padaria.http.response :as resp]))

(defn- log
  [& partes]
  (println (str/join " " partes))
  (flush))

(defn- falha-de-leitura
  "Trata um erro lançado pelo accept. Ociosidade (accept-timeout) apenas volta
  ao laço; requisição malformada recebe 400 na mesma conexão."
  [srv e]
  (when-not (= :accept-timeout (:kind e))
    (log "requisição rejeitada:" (:kind e))
    (http-server-respond srv (resp/texto 400 "Requisição inválida\n")))
  :continuar)

(defn- atender
  "Executa `handler` sobre `req`; qualquer exceção vira 500."
  [handler req]
  (try
    (handler req)
    (catch Throwable e
      (log "erro no handler:" (str e))
      (resp/html 500 "<h1>500</h1><p>Erro interno no servidor.</p>"))))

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
      :else (let [res (atender handler req)]
              (log (name (:method req)) (:path req) "->" (:status res))
              (http-server-respond srv res)
              :continuar))))

(defn iniciar!
  "Abre o listener em 127.0.0.1:`porta` e atende requisições com `handler`
  até receber SIGINT/SIGTERM. Fecha o listener ao sair."
  [porta handler]
  (let [srv (http-server-open porta)]
    (log (str "padaria ouvindo em http://127.0.0.1:" (http-server-port srv)))
    (loop []
      (when (= :continuar (servir-um! srv handler))
        (recur)))
    (http-server-close srv)
    (log "servidor encerrado")))
