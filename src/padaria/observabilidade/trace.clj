;; Tracing manual do web e do relay da outbox. Sem endpoint, não inicializa o
;; SDK nem o exportador, mas o contexto W3C (`traceparent`) continua sendo
;; propagado: web -> outbox (coluna traceparent) -> tarefas -> header Kafka.
;; O processo é single-thread: o contexto corrente fica num atom.
(ns padaria.observabilidade.trace
  (:require [clojure.string :as str])
  (:import (io.opentelemetry.api.common AttributeKey Attributes)
           (io.opentelemetry.api.trace Span SpanContext SpanKind StatusCode TraceFlags TraceState)
           (io.opentelemetry.context Context)
           (io.opentelemetry.exporter.otlp.http.trace OtlpHttpSpanExporter)
           (io.opentelemetry.sdk.resources Resource)
           (io.opentelemetry.sdk.trace SdkTracerProvider)
           (io.opentelemetry.sdk.trace.export BatchSpanProcessor)
           (java.util UUID)))

(def ^:private estado (atom nil))

(def ^:private atual
  "Contexto W3C em curso: {:trace-id :span-id :flags}, ou nil."
  (atom nil))

(defn- hex-aleatorio [n]
  (subs (str/replace (str (UUID/randomUUID)) "-" "") 0 n))

(defn traceparent-atual
  "Cabeçalho W3C do contexto em curso (para gravar na outbox), ou nil."
  []
  (when-let [{:keys [trace-id span-id flags]} @atual]
    (str "00-" trace-id "-" span-id "-" flags)))

(defn- com-contexto [contexto f]
  (let [anterior @atual]
    (reset! atual contexto)
    (try (f) (finally (reset! atual anterior)))))

(defn iniciar!
  ([endpoint] (iniciar! endpoint "padaria-web"))
  ([endpoint servico]
  (when-not (str/blank? endpoint)
    (let [exportador (.build (.setEndpoint (OtlpHttpSpanExporter/builder) endpoint))
          processador (.build (BatchSpanProcessor/builder exportador))
          recurso (Resource/create (Attributes/of (AttributeKey/stringKey "service.name") servico))
          builder (SdkTracerProvider/builder)
          provedor (.build (doto builder
                            (.setResource recurso)
                            (.addSpanProcessor processador)))]
      (reset! estado {:provedor provedor :tracer (.get provedor "padaria")})))))

(defn fechar!
  []
  (when-let [provedor (:provedor @estado)]
    (reset! estado nil)
    (.close provedor)))

(defn ler-traceparent
  "[trace-id span-pai flags] de um cabeçalho W3C válido, ou nil."
  [cabecalho]
  (let [[_ id pai flags] (when (string? cabecalho)
                          (re-matches #"00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})" cabecalho))]
    (when (and id (not= id "00000000000000000000000000000000")
               (not= pai "0000000000000000"))
      [id pai flags])))

(defn- traceparent [req]
  (ler-traceparent (get-in req [:headers :traceparent])))

(defn- builder-filho
  "spanBuilder com pai remoto `[id pai flags]`, ou sem pai."
  [tracer nome tipo [id pai flags]]
  (let [builder (doto (.spanBuilder tracer nome)
                  (.setSpanKind tipo))]
    (if id
      (let [contexto (SpanContext/createFromRemoteParent id pai
                       (TraceFlags/fromHex flags 0) (TraceState/getDefault))]
        (.setParent builder (.storeInContext (Span/wrap contexto) (Context/root))))
      (.setNoParent builder))
    builder))

(defn- contexto-do-span [span]
  (let [sc (.getSpanContext span)]
    {:trace-id (.getTraceId sc) :span-id (.getSpanId sc) :flags (.asHex (.getTraceFlags sc))}))

(defn- com-escopo [span f]
  (try
    (with-open [escopo (.makeCurrent span)]
      (f))
    (catch Throwable e
      (.setStatus span StatusCode/ERROR)
      (throw e))
    (finally (.end span))))

(defn http
  "Executa (f trace-id span), com um span servidor quando a exportação está ativa."
  [req f]
  (let [[id _ flags :as pai] (traceparent req)]
    (if-let [tracer (:tracer @estado)]
      (let [metodo (str/upper-case (name (:method req)))
            builder (doto (builder-filho tracer (str "HTTP " metodo) SpanKind/SERVER pai)
                      (.setAttribute "http.request.method" metodo))
            span (.startSpan builder)
            contexto (contexto-do-span span)]
        (com-escopo span #(com-contexto contexto (fn [] (f (:trace-id contexto) span)))))
      ;; Sem SDK: mantém o trace do cliente (ou cria um) para logs e outbox.
      (let [contexto {:trace-id (or id (hex-aleatorio 32)) :span-id (hex-aleatorio 16) :flags (or flags "01")}]
        (com-contexto contexto #(f (:trace-id contexto) nil))))))

(defn relay
  "Executa (f trace-id traceparent-de-saida) para entregar uma mensagem da
  outbox gravada com `traceparent`. Com o SDK ativo, abre um span filho
  (`outbox kafka <tópico>` PRODUCER, ou `outbox email`) e o propaga; sem SDK,
  repassa o contexto recebido. Sem `traceparent`, (f nil nil)."
  [traceparent canal destino f]
  (let [pai (ler-traceparent traceparent)
        tracer (:tracer @estado)]
    (cond
      (nil? pai) (f nil nil)
      (nil? tracer) (com-contexto {:trace-id (first pai) :span-id (second pai) :flags (nth pai 2)}
                                  #(f (first pai) traceparent))
      :else
      ;; Só o tópico Kafka entra no nome: o destino de e-mail é dado pessoal.
      (let [builder (doto (builder-filho tracer (if (= canal "kafka") (str "outbox kafka " destino) (str "outbox " canal))
                                         (if (= canal "kafka") SpanKind/PRODUCER SpanKind/CLIENT) pai)
                      (.setAttribute "messaging.system" canal)
                      (.setAttribute "messaging.operation.type" "send"))
            _ (when (= canal "kafka") (.setAttribute builder "messaging.destination.name" destino))
            span (.startSpan builder)
            contexto (contexto-do-span span)]
        (com-escopo span
                    #(com-contexto contexto
                                   (fn [] (f (:trace-id contexto) (traceparent-atual)))))))))

(defn resposta! [span status]
  (when span
    (.setAttribute span "http.response.status_code" (long status))
    (when (>= status 500)
      (.setStatus span StatusCode/ERROR))))

(defn sql
  "Cria span JDBC apenas durante um trace ativo, sem registrar SQL ou parâmetros."
  [operacao f]
  (if-let [tracer (:tracer @estado)]
    (if (.isValid (.getSpanContext (Span/current)))
      (let [builder (doto (.spanBuilder tracer (str "postgresql " operacao))
                      (.setSpanKind SpanKind/CLIENT)
                      (.setAttribute "db.system.name" "postgresql")
                      (.setAttribute "db.operation.name" operacao))]
        (com-escopo (.startSpan builder) f))
      (f))
    (f)))
