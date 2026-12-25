;; bakery.util.pix-test — testes unitários de bakery.pix.
(ns bakery.util.pix-test
  (:require [clojure.string :as str]
            [bakery.util.pix :as pix]
            [bakery.test-support :refer [check]]))

(defn- test-pix []
  (check "CRC16-CCITT-FALSE de referência" "29B1" (format "%04X" (pix/crc16 "123456789")))
  (check "xor aritmético" [6 0 65535] [(pix/xor 5 3) (pix/xor 7 7) (pix/xor 0 65535)])
  (check "ascii remove acentos e corta" "Pao de acucar" (pix/ascii "Pão de açúcar™" 13))
  (check "txid só alfanumérico" "PDV42" (pix/txid "PDV-" 42))
  (let [p (pix/payload {:key "pix@padaria.local" :name "Padaria São João" :city "São Paulo" :value "12.50" :txid "PDV7"})]
    (check "payload começa pelo formato e GUI do PIX" true
               (str/starts-with? p "00020101021226390014br.gov.bcb.pix0117pix@padaria.local"))
    (check "valor, país, nome e cidade sem acento" true
               (str/includes? p "540512.505802BR5916PADARIA SAO JOAO6009SAO PAULO"))
    (check "txid no campo 62/05" true (str/includes? p "62080504PDV76304"))
    (check "CRC confere" true (pix/valid-crc? p))
    (check "CRC adulterado não confere" false (pix/valid-crc? (str (subs p 0 (- (count p) 1)) "0")))))

(defn run-tests
  "Executa os testes de bakery.pix."
  []
  (test-pix))
