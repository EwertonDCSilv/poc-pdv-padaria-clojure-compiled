;; padaria.util.pix-test — testes unitários de padaria.pix.
(ns padaria.util.pix-test
  (:require [clojure.string :as str]
            [padaria.util.pix :as pix]
            [padaria.teste :refer [verificar]]))

(defn- testar-pix []
  (verificar "CRC16-CCITT-FALSE de referência" "29B1" (format "%04X" (pix/crc16 "123456789")))
  (verificar "xor aritmético" [6 0 65535] [(pix/xor 5 3) (pix/xor 7 7) (pix/xor 0 65535)])
  (verificar "ascii remove acentos e corta" "Pao de acucar" (pix/ascii "Pão de açúcar™" 13))
  (verificar "txid só alfanumérico" "PDV42" (pix/txid "PDV-" 42))
  (let [p (pix/payload {:chave "pix@padaria.local" :nome "Padaria São João" :cidade "São Paulo" :valor "12.50" :txid "PDV7"})]
    (verificar "payload começa pelo formato e GUI do PIX" true
               (str/starts-with? p "00020101021226390014br.gov.bcb.pix0117pix@padaria.local"))
    (verificar "valor, país, nome e cidade sem acento" true
               (str/includes? p "540512.505802BR5916PADARIA SAO JOAO6009SAO PAULO"))
    (verificar "txid no campo 62/05" true (str/includes? p "62080504PDV76304"))
    (verificar "CRC confere" true (pix/crc-valido? p))
    (verificar "CRC adulterado não confere" false (pix/crc-valido? (str (subs p 0 (- (count p) 1)) "0")))))

(defn testar
  "Executa os testes de padaria.pix."
  []
  (testar-pix))
