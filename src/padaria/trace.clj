;; Tracing manual do web. Sem endpoint, não inicializa o SDK nem o exportador.
(ns padaria.trace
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

(defn iniciar!
  [endpoint]
  (when-not (str/blank? endpoint)
    (let [exportador (.build (.setEndpoint (OtlpHttpSpanExporter/builder) endpoint))
          processador (.build (BatchSpanProcessor/builder exportador))
          recurso (Resource/create (Attributes/of (AttributeKey/stringKey "service.name") "padaria-web"))
          builder (SdkTracerProvider/builder)
          provedor (.build (doto builder
                            (.setResource recurso)
                            (.addSpanProcessor processador)))]
      (reset! estado {:provedor provedor :tracer (.get provedor "padaria")}))))

(defn fechar!
  []
  (when-let [provedor (:provedor @estado)]
    (reset! estado nil)
    (.close provedor)))

(defn- traceparent [req]
  (let [cabecalho (get-in req [:headers :traceparent])
        [_ id pai flags] (when (string? cabecalho)
                          (re-matches #"00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})" cabecalho))]
    (when (and id (not= id "00000000000000000000000000000000")
               (not= pai "0000000000000000"))
      [id pai flags])))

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
  (let [[id pai flags] (traceparent req)]
    (if-let [tracer (:tracer @estado)]
      (let [metodo (str/upper-case (name (:method req)))
            builder (doto (.spanBuilder tracer (str "HTTP " metodo))
                      (.setSpanKind SpanKind/SERVER)
                      (.setAttribute "http.request.method" metodo))
            _ (if id
                (let [contexto (SpanContext/createFromRemoteParent id pai
                                 (TraceFlags/fromHex flags 0) (TraceState/getDefault))]
                  (.setParent builder (.storeInContext (Span/wrap contexto) (Context/root))))
                (.setNoParent builder))
            span (.startSpan builder)]
        (com-escopo span #(f (.getTraceId (.getSpanContext span)) span)))
      (f (or id (str/replace (str (UUID/randomUUID)) "-" "")) nil))))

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
