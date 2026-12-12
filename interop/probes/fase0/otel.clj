(ns probes.fase0.otel
  (:require [sonda :refer [caso conferir]])
  (:import (io.opentelemetry.api.trace Span)
           (io.opentelemetry.exporter.otlp.http.trace OtlpHttpSpanExporter)
           (io.opentelemetry.sdk.trace SdkTracerProvider)
           (io.opentelemetry.sdk.trace.export BatchSpanProcessor)
           (java.util.concurrent TimeUnit)))

(caso "OpenTelemetry preserva contexto e exporta spans via OTLP HTTP"
      #(let [exportador (.build (.setEndpoint (OtlpHttpSpanExporter/builder)
                                              (System/getenv "SONDA_OTLP_URL")))
             processador (.build (BatchSpanProcessor/builder exportador))
             provedor (.build (.addSpanProcessor (SdkTracerProvider/builder) processador))]
         (with-open [sdk provedor]
           (let [tracer (.get sdk "padaria-sonda")
                 pai (.startSpan (.spanBuilder tracer "padaria.sonda.venda"))]
             (try
               (with-open [escopo (.makeCurrent pai)]
                 (let [ctx (.getSpanContext pai)
                       filho (.startSpan (.spanBuilder tracer "padaria.sonda.postgres"))]
                   (try
                     (conferir (.getSpanId ctx) (.getSpanId (.getSpanContext (Span/current))))
                     (conferir (.getTraceId ctx) (.getTraceId (.getSpanContext filho)))
                     (conferir true (not= (.getSpanId ctx) (.getSpanId (.getSpanContext filho))))
                     (finally (.end filho)))))
               (finally (.end pai))))
           (conferir false (.isValid (.getSpanContext (Span/current))))
           (let [envio (.forceFlush sdk)]
             (.join envio 10 TimeUnit/SECONDS)
             (conferir true (.isSuccess envio))))))
