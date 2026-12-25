(ns probes.phase0.otel
  (:require [probe :refer [check-case reconcile]])
  (:import (io.opentelemetry.api.trace Span)
           (io.opentelemetry.exporter.otlp.http.trace OtlpHttpSpanExporter)
           (io.opentelemetry.sdk.trace SdkTracerProvider)
           (io.opentelemetry.sdk.trace.export BatchSpanProcessor)
           (java.util.concurrent TimeUnit)))

(check-case "OpenTelemetry preserva contexto e exporta spans via OTLP HTTP"
      #(let [exporter (.build (.setEndpoint (OtlpHttpSpanExporter/builder)
                                              (System/getenv "PROBE_OTLP_URL")))
             processor (.build (BatchSpanProcessor/builder exporter))
             provider (.build (.addSpanProcessor (SdkTracerProvider/builder) processor))]
         (with-open [sdk provider]
           (let [tracer (.get sdk "bakery-probe")
                 parent (.startSpan (.spanBuilder tracer "bakery.probe.sale"))]
             (try
               (with-open [scope (.makeCurrent parent)]
                 (let [ctx (.getSpanContext parent)
                       child (.startSpan (.spanBuilder tracer "bakery.probe.postgres"))]
                   (try
                     (reconcile (.getSpanId ctx) (.getSpanId (.getSpanContext (Span/current))))
                     (reconcile (.getTraceId ctx) (.getTraceId (.getSpanContext child)))
                     (reconcile true (not= (.getSpanId ctx) (.getSpanId (.getSpanContext child))))
                     (finally (.end child)))))
               (finally (.end parent))))
           (reconcile false (.isValid (.getSpanContext (Span/current))))
           (let [sending (.forceFlush sdk)]
             (.join sending 10 TimeUnit/SECONDS)
             (reconcile true (.isSuccess sending))))))
