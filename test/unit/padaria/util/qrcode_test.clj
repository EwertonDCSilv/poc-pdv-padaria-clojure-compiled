;; padaria.util.qrcode-test — testes unitários de padaria.qrcode.
(ns padaria.util.qrcode-test
  (:require [clojure.string :as str]
            [padaria.util.qrcode :as qrcode]
            [padaria.teste :refer [verificar]]))

(defn- testar-qr []
  (let [q (qrcode/gerar "PADARIA")]
    (verificar "QR versão 1 com margem: 21 + 8 módulos" 29 (:tamanho q))
    (verificar "primeiro trecho é o canto do padrão de posição" true (str/starts-with? (:caminho q) "M4 4h7v1h-7z"))
    (verificar "SVG sem texto do usuário" true (str/includes? (qrcode/svg q) "viewBox=\"0 0 29 29\""))))

(defn testar
  "Executa os testes de padaria.qrcode."
  []
  (testar-qr))
