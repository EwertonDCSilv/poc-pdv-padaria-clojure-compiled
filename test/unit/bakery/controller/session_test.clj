;; bakery.controller.session-test — testes unitários de bakery.controller.session.
(ns bakery.controller.session-test
  (:require [bakery.controller.session :as ctl]
            [bakery.test-support :refer [check]]))

(defn- test-client-ip []
  (let [req (fn [trust ip] {:config {:trust-proxy trust} :headers {:x-real-ip ip}})]
    (check "X-Real-IP só vale com proxy confiável" [nil "10.0.0.7" "2001:db8::1"]
               [(ctl/client-ip (req false "10.0.0.7")) (ctl/client-ip (req true " 10.0.0.7 "))
                (ctl/client-ip (req true "2001:db8::1"))])
    (check "X-Real-IP malformado é ignorado" [nil nil nil]
               [(ctl/client-ip (req true "1.2.3.4, 5.6.7.8")) (ctl/client-ip (req true "<script>"))
                (ctl/client-ip (req true nil))])))

(defn run-tests
  "Executa os testes de bakery.controller.session."
  []
  (test-client-ip))
