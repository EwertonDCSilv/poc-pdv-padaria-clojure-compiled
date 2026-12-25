;; bakery.util.security — hash de senha (PBKDF2), tokens aleatórios e token
;; anti-CSRF via JCA.
;;
;; A ponte JVM copia as alterações de SecureRandom.nextBytes de volta para o buffer nativo.
(ns bakery.util.security
  (:require [clojure.string :as str])
  (:import (java.security MessageDigest SecureRandom)
           (java.util HexFormat)
           (javax.crypto SecretKeyFactory)
           (javax.crypto.spec PBEKeySpec)))

(def ^:private algorithm "PBKDF2WithHmacSHA256")
(def ^:private iterations 120000)
(def ^:private key-bits 256)

(def ^:private random (atom nil))

(defn- secure-random []
  (or @random (reset! random (SecureRandom.))))

(defn- hex [] (HexFormat/of))

(defn- random-bytes
  "Array com `n` bytes de SecureRandom."
  [n]
  (let [buf (byte-array n)]
    (.nextBytes (secure-random) buf)
    buf))

(defn token
  "Token aleatório de 32 bytes em hexadecimal (64 caracteres)."
  []
  (.formatHex (hex) (random-bytes 32)))

(def ^:private csrf-prefix
  "\"csrf:\" em hexadecimal: os bytes entram no SHA-256 sem conversão de texto
  pela ponte (String é do registro nativo)."
  "637372663a")

(defn csrf
  "Token anti-CSRF da sessão: SHA-256 de \"csrf:\" seguido dos 32 bytes do
  token de sessão (hex). Fixo durante a sessão, não precisa de tabela e não
  revela o token do cookie HttpOnly."
  [session-token]
  (let [h (hex)
        md (MessageDigest/getInstance "SHA-256")]
    (.update md (.parseHex h csrf-prefix))
    (.formatHex h (.digest md (.parseHex h session-token)))))

(defn csrf-matches?
  "Verdadeiro se `received` é o token anti-CSRF da sessão. Comparação em tempo
  constante (MessageDigest/isEqual)."
  [session-token received]
  (boolean
   (and (string? session-token) (re-matches #"[0-9a-f]{64}" session-token)
        (string? received) (re-matches #"[0-9a-f]{64}" received)
        (let [h (hex)]
          (MessageDigest/isEqual (.parseHex h (csrf session-token)) (.parseHex h received))))))

(defn- derive
  "Chave PBKDF2 (byte[]) da `password` com o sal `salt` (byte[])."
  [password salt n]
  (let [spec (PBEKeySpec. (.toCharArray password) salt n key-bits)]
    (try
      (.getEncoded (.generateSecret (SecretKeyFactory/getInstance algorithm) spec))
      (finally (.clearPassword spec)))))

(defn hash-password
  "Hash armazenável: pbkdf2-sha256$iteracoes$sal-hex$hash-hex."
  [password]
  (let [salt (random-bytes 16)]
    (str "pbkdf2-sha256$" iterations "$" (.formatHex (hex) salt) "$"
         (.formatHex (hex) (derive password salt iterations)))))

(defn password-matches?
  "Verdadeiro se `password` gera o mesmo hash que `stored`. A comparação usa
  MessageDigest/isEqual (tempo constante) sobre os arrays de bytes."
  [password stored]
  (let [[schema n salt expected] (str/split (str stored) #"\$")]
    (if (and (= schema "pbkdf2-sha256") n salt expected)
      (let [h (hex)
            obtained (derive password (.parseHex h salt) (Long/parseLong n))]
        (MessageDigest/isEqual obtained (.parseHex h expected)))
      false)))
