;; padaria.pix — payload "copia e cola" do PIX (BR Code, padrão EMV MPM).
;;
;; Cada campo é ID (2 dígitos) + tamanho (2 dígitos) + valor; o último campo
;; (63) é o CRC16-CCITT-FALSE (polinômio 0x1021, início 0xFFFF) do payload
;; inteiro. O compilador nativo não tem bit-and/bit-xor, e o master f699f62
;; não lê literais hexadecimais (a issue #17 do compilador os adiciona). Por
;; isso o CRC é aritmético: o XOR é feito bit a bit com quot/mod, e a tabela de
;; 256 entradas é calculada uma vez (delay). str/upper-case do runtime nativo
;; só converte ASCII, então os acentos são removidos antes.
(ns padaria.pix
  (:require [clojure.string :as str]))

(def ^:private poli 4129)          ; 0x1021
(def ^:private inicio 65535)       ; 0xFFFF
(def ^:private bit-alto 32768)     ; 0x8000
(def ^:private modulo 65536)

(defn xor
  "XOR de dois inteiros entre 0 e 65535."
  [a b]
  (loop [i 0 a a b b acc 0 peso 1]
    (if (= i 16)
      acc
      (recur (inc i) (quot a 2) (quot b 2)
             (if (= (mod a 2) (mod b 2)) acc (+ acc peso))
             (* peso 2)))))

(defn- passo-byte
  "CRC de 8 deslocamentos a partir de `crc`."
  [crc]
  (loop [crc crc i 0]
    (if (= i 8)
      crc
      (let [deslocado (mod (* crc 2) modulo)]
        (recur (if (< crc bit-alto) deslocado (xor deslocado poli)) (inc i))))))

(def ^:private tabela
  (delay (mapv #(passo-byte (* % 256)) (range 256))))

(defn crc16
  "CRC16-CCITT-FALSE do texto ASCII `s` (\"123456789\" -> 0x29B1)."
  [s]
  (reduce (fn [crc c]
            (let [indice (xor (quot crc 256) (int c))]
              (xor (mod (* crc 256) modulo) (nth @tabela indice))))
          inicio
          s))

(def ^:private sem-acento
  (zipmap "áàâãäéèêëíìîïóòôõöúùûüçñÁÀÂÃÄÉÈÊËÍÌÎÏÓÒÔÕÖÚÙÛÜÇÑ"
          "aaaaaeeeeiiiiooooouuuucnAAAAAEEEEIIIIOOOOOUUUUCN"))

(defn ascii
  "Remove acentos e caracteres fora do ASCII imprimível; corta em `max`."
  [s max]
  (let [limpo (str/join "" (keep (fn [c]
                                   (let [c (get sem-acento c c)
                                         n (int c)]
                                     (when (and (>= n 32) (<= n 126)) c)))
                                 (str s)))]
    (if (> (count limpo) max) (subs limpo 0 max) limpo)))

(defn- campo
  [id valor]
  (str id (format "%02d" (count valor)) valor))

(defn txid
  "Identificador da transação: só letras e dígitos, até 25 caracteres."
  [prefixo id]
  (ascii (str/replace (str prefixo id) #"[^A-Za-z0-9]" "") 25))

(defn payload
  "Texto \"copia e cola\" de uma cobrança de `valor` (\"12.50\") para a
  `chave` PIX do recebedor `nome` em `cidade`, identificada por `txid`."
  [{:keys [chave nome cidade valor txid]}]
  (let [conta (str (campo "00" "br.gov.bcb.pix") (campo "01" chave))
        base (str (campo "00" "01")
                  (campo "01" "12")
                  (campo "26" conta)
                  (campo "52" "0000")
                  (campo "53" "986")
                  (campo "54" valor)
                  (campo "58" "BR")
                  (campo "59" (str/upper-case (ascii nome 25)))
                  (campo "60" (str/upper-case (ascii cidade 15)))
                  (campo "62" (campo "05" txid))
                  "6304")]
    (str base (format "%04X" (crc16 base)))))

(defn crc-valido?
  "Confere o CRC dos 4 últimos caracteres de um payload."
  [p]
  (and (> (count p) 4)
       (= (subs p (- (count p) 4)) (format "%04X" (crc16 (subs p 0 (- (count p) 4)))))))
