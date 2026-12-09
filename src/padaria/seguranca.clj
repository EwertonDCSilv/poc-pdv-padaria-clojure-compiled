;; padaria.seguranca — hash de senha (PBKDF2) e tokens aleatórios via JCA.
;;
;; Arrays de bytes nativos não atravessam a ponte JVM (chegam como null), e
;; byte[] devolvido pelo Java não é legível no nativo (count dá 0, seq/vec
;; derrubam o processo). Por isso todos os bytes ficam do lado Java: o sal é
;; gerado com SecureRandom.nextBytes sobre um byte[] Java (criado por
;; HexFormat.parseHex) e só hexadecimal cruza a fronteira.
(ns padaria.seguranca
  (:require [clojure.string :as str])
  (:import (java.security MessageDigest SecureRandom)
           (java.util HexFormat)
           (javax.crypto SecretKeyFactory)
           (javax.crypto.spec PBEKeySpec)))

(def ^:private algoritmo "PBKDF2WithHmacSHA256")
(def ^:private iteracoes 120000)
(def ^:private bits-chave 256)

(def ^:private aleatorio (atom nil))

(defn- secure-random []
  (or @aleatorio (reset! aleatorio (SecureRandom.))))

(defn- hex [] (HexFormat/of))

(defn- bytes-aleatorios
  "byte[] Java (handle) com `n` bytes de SecureRandom."
  [n]
  (let [buf (.parseHex (hex) (str/join "" (repeat (* 2 n) "0")))]
    (.nextBytes (secure-random) buf)
    buf))

(defn token
  "Token aleatório de 32 bytes em hexadecimal (64 caracteres)."
  []
  (.formatHex (hex) (bytes-aleatorios 32)))

(defn- derivar
  "Chave PBKDF2 (byte[] Java) da `senha` com o sal `sal` (byte[] Java)."
  [senha sal n]
  (let [spec (PBEKeySpec. (.toCharArray senha) sal n bits-chave)]
    (try
      (.getEncoded (.generateSecret (SecretKeyFactory/getInstance algoritmo) spec))
      (finally (.clearPassword spec)))))

(defn hash-senha
  "Hash armazenável: pbkdf2-sha256$iteracoes$sal-hex$hash-hex."
  [senha]
  (let [sal (bytes-aleatorios 16)]
    (str "pbkdf2-sha256$" iteracoes "$" (.formatHex (hex) sal) "$"
         (.formatHex (hex) (derivar senha sal iteracoes)))))

(defn senha-confere?
  "Verdadeiro se `senha` gera o mesmo hash que `armazenado`. A comparação usa
  MessageDigest/isEqual (tempo constante) sobre byte[] Java."
  [senha armazenado]
  (let [[esquema n sal esperado] (str/split (str armazenado) #"\$")]
    (if (and (= esquema "pbkdf2-sha256") n sal esperado)
      (let [h (hex)
            obtido (derivar senha (.parseHex h sal) (Long/parseLong n))]
        (MessageDigest/isEqual obtido (.parseHex h esperado)))
      false)))
