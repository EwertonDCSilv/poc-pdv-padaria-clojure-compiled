;; bakery.util.pix — payload "copia e cola" do PIX (BR Code, padrão EMV MPM).
;;
;; Cada campo é ID (2 dígitos) + tamanho (2 dígitos) + valor; o último campo
;; (63) é o CRC16-CCITT-FALSE (polinômio 0x1021, início 0xFFFF) do payload
;; inteiro. O compilador nativo não tem bit-and/bit-xor, então o CRC é
;; aritmético: o XOR é feito bit a bit com quot/mod, e a tabela de 256
;; entradas é calculada uma vez (delay). str/upper-case do runtime nativo
;; só converte ASCII, então os acentos são removidos antes.
(ns bakery.util.pix
  (:require [clojure.string :as str]))

(def ^:private poli 0x1021)
(def ^:private start 0xFFFF)
(def ^:private high-bit 0x8000)
(def ^:private modulo 0x10000)

(defn xor
  "XOR de dois inteiros entre 0 e 65535."
  [a b]
  (loop [i 0 a a b b acc 0 weight 1]
    (if (= i 16)
      acc
      (recur (inc i) (quot a 2) (quot b 2)
             (if (= (mod a 2) (mod b 2)) acc (+ acc weight))
             (* weight 2)))))

(defn- step-byte
  "CRC de 8 deslocamentos a partir de `crc`."
  [crc]
  (loop [crc crc i 0]
    (if (= i 8)
      crc
      (let [shifted (mod (* crc 2) modulo)]
        (recur (if (< crc high-bit) shifted (xor shifted poli)) (inc i))))))

(def ^:private table
  (delay (mapv #(step-byte (* % 256)) (range 256))))

(defn crc16
  "CRC16-CCITT-FALSE do texto ASCII `s` (\"123456789\" -> 0x29B1)."
  [s]
  (reduce (fn [crc c]
            (let [index (xor (quot crc 256) (int c))]
              (xor (mod (* crc 256) modulo) (nth @table index))))
          start
          s))

(def ^:private no-accent
  (zipmap "áàâãäéèêëíìîïóòôõöúùûüçñÁÀÂÃÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇÑ"
          "aaaaaeeeeiiiiooooouuuucnAAAAAEEEEIIIIOOOOOUUUUCN"))

(defn ascii
  "Remove acentos e caracteres fora do ASCII imprimível; corta em `max`."
  [s max]
  (let [clean (str/join "" (keep (fn [c]
                                   (let [c (get no-accent c c)
                                         n (int c)]
                                     (when (and (>= n 32) (<= n 126)) c)))
                                 (str s)))]
    (if (> (count clean) max) (subs clean 0 max) clean)))

(defn- field
  [id value]
  (str id (format "%02d" (count value)) value))

(defn txid
  "Identificador da transação: só letras e dígitos, até 25 caracteres."
  [prefix id]
  (ascii (str/replace (str prefix id) #"[^A-Za-z0-9]" "") 25))

(defn payload
  "Texto \"copia e cola\" de uma cobrança de `value` (\"12.50\") para a
  `key` PIX do recebedor `name` em `city`, identificada por `txid`."
  [{:keys [key name city value txid]}]
  (let [account (str (field "00" "br.gov.bcb.pix") (field "01" key))
        base (str (field "00" "01")
                  (field "01" "12")
                  (field "26" account)
                  (field "52" "0000")
                  (field "53" "986")
                  (field "54" value)
                  (field "58" "BR")
                  (field "59" (str/upper-case (ascii name 25)))
                  (field "60" (str/upper-case (ascii city 15)))
                  (field "62" (field "05" txid))
                  "6304")]
    (str base (format "%04X" (crc16 base)))))

(defn valid-crc?
  "Confere o CRC dos 4 últimos caracteres de um payload."
  [p]
  (and (> (count p) 4)
       (= (subs p (- (count p) 4)) (format "%04X" (crc16 (subs p 0 (- (count p) 4)))))))
