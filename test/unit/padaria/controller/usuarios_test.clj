;; padaria.controller.usuarios-test — testes unitários de padaria.controller.usuarios.
(ns padaria.controller.usuarios-test
  (:require [padaria.controller.usuarios :as ctl]
            [padaria.teste :refer [verificar]]))

(defn- testar-ip-cliente []
  (let [req (fn [confiar ip] {:config {:confiar-proxy confiar} :headers {:x-real-ip ip}})]
    (verificar "X-Real-IP só vale com proxy confiável" [nil "10.0.0.7" "2001:db8::1"]
               [(ctl/ip-cliente (req false "10.0.0.7")) (ctl/ip-cliente (req true " 10.0.0.7 "))
                (ctl/ip-cliente (req true "2001:db8::1"))])
    (verificar "X-Real-IP malformado é ignorado" [nil nil nil]
               [(ctl/ip-cliente (req true "1.2.3.4, 5.6.7.8")) (ctl/ip-cliente (req true "<script>"))
                (ctl/ip-cliente (req true nil))])))

(defn testar
  "Executa os testes de padaria.controller.usuarios."
  []
  (testar-ip-cliente))
