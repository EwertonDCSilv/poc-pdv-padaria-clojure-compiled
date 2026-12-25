(ns probes.phase0.micrometer
  (:require [clojure.string :as str]
            [probe :refer [check-case reconcile]])
  (:import (io.micrometer.core.instrument Counter Timer)
           (io.micrometer.prometheusmetrics PrometheusConfig PrometheusMeterRegistry)))

(check-case "Micrometer exporta contador e timer no scrape Prometheus"
      #(with-open [record (PrometheusMeterRegistry. PrometheusConfig/DEFAULT)]
         (let [counter (.register (.tag (Counter/builder "bakery.probe.orders") "origin" "local") record)
               timer (.register (Timer/builder "bakery.probe.latency") record)
               amostra (Timer/start record)]
           (.increment counter)
           (.stop amostra timer)
           (let [scrape (.scrape record)]
             (reconcile true (str/includes? scrape "bakery_probe_orders_total{origin=\"local\"} 1.0"))
             (reconcile true (str/includes? scrape "bakery_probe_latency_seconds_count 1"))))))
