;; bakery.util.qrcode-test — testes unitários de bakery.qrcode.
(ns bakery.util.qrcode-test
  (:require [clojure.string :as str]
            [bakery.util.qrcode :as qrcode]
            [bakery.test-support :refer [check]]))

(defn- test-qr []
  (let [q (qrcode/generate "PADARIA")]
    (check "QR versão 1 com margem: 21 + 8 módulos" 29 (:size q))
    (check "primeiro trecho é o canto do padrão de posição" true (str/starts-with? (:path q) "M4 4h7v1h-7z"))
    (check "SVG sem texto do usuário" true (str/includes? (qrcode/svg q) "viewBox=\"0 0 29 29\""))))

(defn run-tests
  "Executa os testes de bakery.qrcode."
  []
  (test-qr))
