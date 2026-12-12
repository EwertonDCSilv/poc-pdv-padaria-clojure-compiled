(ns probes.fase0.micrometer
  (:require [clojure.string :as str]
            [sonda :refer [caso conferir]])
  (:import (io.micrometer.core.instrument Counter Timer)
           (io.micrometer.prometheusmetrics PrometheusConfig PrometheusMeterRegistry)))

(caso "Micrometer exporta contador e timer no scrape Prometheus"
      #(with-open [registro (PrometheusMeterRegistry. PrometheusConfig/DEFAULT)]
         (let [contador (.register (.tag (Counter/builder "padaria.sonda.pedidos") "origem" "local") registro)
               timer (.register (Timer/builder "padaria.sonda.latencia") registro)
               amostra (Timer/start registro)]
           (.increment contador)
           (.stop amostra timer)
           (let [scrape (.scrape registro)]
             (conferir true (str/includes? scrape "padaria_sonda_pedidos_total{origem=\"local\"} 1.0"))
             (conferir true (str/includes? scrape "padaria_sonda_latencia_seconds_count 1"))))))
