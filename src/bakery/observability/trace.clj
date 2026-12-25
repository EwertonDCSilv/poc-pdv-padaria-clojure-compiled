;; Tracing manual do web e do relay da outbox. Sem endpoint, não inicializa o
;; SDK nem o exportador, mas o contexto W3C (`traceparent`) continua sendo
;; propagado: web -> outbox (coluna traceparent) -> tarefas -> header Kafka.
;; O processo é single-thread: o contexto corrente fica num atom.
(ns bakery.observability.trace
  (:require [clojure.string :as str])
  (:import (io.opentelemetry.api.common AttributeKey Attributes)
           (io.opentelemetry.api.trace Span SpanContext SpanKind StatusCode TraceFlags TraceState)
           (io.opentelemetry.context Context)
           (io.opentelemetry.exporter.otlp.http.trace OtlpHttpSpanExporter)
           (io.opentelemetry.sdk.resources Resource)
           (io.opentelemetry.sdk.trace SdkTracerProvider)
           (io.opentelemetry.sdk.trace.export BatchSpanProcessor)
           (java.util UUID)))

(def ^:private state (atom nil))

(def ^:private current
  "Contexto W3C em curso: {:trace-id :span-id :flags}, ou nil."
  (atom nil))

(defn- random-hex [n]
  (subs (str/replace (str (UUID/randomUUID)) "-" "") 0 n))

(defn current-traceparent
  "Cabeçalho W3C do contexto em curso (para gravar na outbox), ou nil."
  []
  (when-let [{:keys [trace-id span-id flags]} @current]
    (str "00-" trace-id "-" span-id "-" flags)))

(defn- with-context [context f]
  (let [anterior @current]
    (reset! current context)
    (try (f) (finally (reset! current anterior)))))

(defn start!
  ([endpoint] (start! endpoint "bakery-web"))
  ([endpoint service]
  (when-not (str/blank? endpoint)
    (let [exporter (.build (.setEndpoint (OtlpHttpSpanExporter/builder) endpoint))
          processor (.build (BatchSpanProcessor/builder exporter))
          resource (Resource/create (Attributes/of (AttributeKey/stringKey "service.name") service))
          builder (SdkTracerProvider/builder)
          provider (.build (doto builder
                            (.setResource resource)
                            (.addSpanProcessor processor)))]
      (reset! state {:provider provider :tracer (.get provider "bakery")})))))

(defn close!
  []
  (when-let [provider (:provider @state)]
    (reset! state nil)
    (.close provider)))

(defn parse-traceparent
  "[trace-id span-pai flags] de um cabeçalho W3C válido, ou nil."
  [header]
  (let [[_ id parent flags] (when (string? header)
                          (re-matches #"00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})" header))]
    (when (and id (not= id "00000000000000000000000000000000")
               (not= parent "0000000000000000"))
      [id parent flags])))

(defn- traceparent [req]
  (parse-traceparent (get-in req [:headers :traceparent])))

(defn- child-builder
  "spanBuilder com pai remoto `[id pai flags]`, ou sem pai."
  [tracer name kind [id parent flags]]
  (let [builder (doto (.spanBuilder tracer name)
                  (.setSpanKind kind))]
    (if id
      (let [context (SpanContext/createFromRemoteParent id parent
                       (TraceFlags/fromHex flags 0) (TraceState/getDefault))]
        (.setParent builder (.storeInContext (Span/wrap context) (Context/root))))
      (.setNoParent builder))
    builder))

(defn- span-context [span]
  (let [sc (.getSpanContext span)]
    {:trace-id (.getTraceId sc) :span-id (.getSpanId sc) :flags (.asHex (.getTraceFlags sc))}))

(defn- with-scope [span f]
  (try
    (with-open [scope (.makeCurrent span)]
      (f))
    (catch Throwable e
      (.setStatus span StatusCode/ERROR)
      (throw e))
    (finally (.end span))))

(defn http
  "Executa (f trace-id span), com um span servidor quando a exportação está ativa."
  [req f]
  (let [[id _ flags :as parent] (traceparent req)]
    (if-let [tracer (:tracer @state)]
      (let [method (str/upper-case (name (:method req)))
            builder (doto (child-builder tracer (str "HTTP " method) SpanKind/SERVER parent)
                      (.setAttribute "http.request.method" method))
            span (.startSpan builder)
            context (span-context span)]
        (with-scope span #(with-context context (fn [] (f (:trace-id context) span)))))
      ;; Sem SDK: mantém o trace do cliente (ou cria um) para logs e outbox.
      (let [context {:trace-id (or id (random-hex 32)) :span-id (random-hex 16) :flags (or flags "01")}]
        (with-context context #(f (:trace-id context) nil))))))

(defn relay
  "Executa (f trace-id traceparent-de-saida) para entregar uma mensagem da
  outbox gravada com `traceparent`. Com o SDK ativo, abre um span filho
  (`outbox kafka <tópico>` PRODUCER, ou `outbox email`) e o propaga; sem SDK,
  repassa o contexto recebido. Sem `traceparent`, (f nil nil)."
  [traceparent channel destination f]
  (let [parent (parse-traceparent traceparent)
        tracer (:tracer @state)]
    (cond
      (nil? parent) (f nil nil)
      (nil? tracer) (with-context {:trace-id (first parent) :span-id (second parent) :flags (nth parent 2)}
                                  #(f (first parent) traceparent))
      :else
      ;; Só o tópico Kafka entra no nome: o destino de e-mail é dado pessoal.
      (let [builder (doto (child-builder tracer (if (= channel "kafka") (str "outbox kafka " destination) (str "outbox " channel))
                                         (if (= channel "kafka") SpanKind/PRODUCER SpanKind/CLIENT) parent)
                      (.setAttribute "messaging.system" channel)
                      (.setAttribute "messaging.operation.type" "send"))
            _ (when (= channel "kafka") (.setAttribute builder "messaging.destination.name" destination))
            span (.startSpan builder)
            context (span-context span)]
        (with-scope span
                    #(with-context context
                                   (fn [] (f (:trace-id context) (current-traceparent)))))))))

(defn response! [span status]
  (when span
    (.setAttribute span "http.response.status_code" (long status))
    (when (>= status 500)
      (.setStatus span StatusCode/ERROR))))

(defn sql
  "Cria span JDBC apenas durante um trace ativo, sem registrar SQL ou parâmetros."
  [operation f]
  (if-let [tracer (:tracer @state)]
    (if (.isValid (.getSpanContext (Span/current)))
      (let [builder (doto (.spanBuilder tracer (str "postgresql " operation))
                      (.setSpanKind SpanKind/CLIENT)
                      (.setAttribute "db.system.name" "postgresql")
                      (.setAttribute "db.operation.name" operation))]
        (with-scope (.startSpan builder) f))
      (f))
    (f)))
