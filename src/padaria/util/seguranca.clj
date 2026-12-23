;; padaria.util.seguranca — hash de senha (PBKDF2), tokens aleatórios e token
;; anti-CSRF via JCA.
;;
;; A ponte JVM copia as alterações de SecureRandom.nextBytes de volta para o buffer nativo.
(ns padaria.util.seguranca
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
  "Array com `n` bytes de SecureRandom."
  [n]
  (let [buf (byte-array n)]
    (.nextBytes (secure-random) buf)
    buf))

(defn token
  "Token aleatório de 32 bytes em hexadecimal (64 caracteres)."
  []
  (.formatHex (hex) (bytes-aleatorios 32)))

(def ^:private prefixo-csrf
  "\"csrf:\" em hexadecimal: os bytes entram no SHA-256 sem conversão de texto
  pela ponte (String é do registro nativo)."
  "637372663a")

(defn csrf
  "Token anti-CSRF da sessão: SHA-256 de \"csrf:\" seguido dos 32 bytes do
  token de sessão (hex). Fixo durante a sessão, não precisa de tabela e não
  revela o token do cookie HttpOnly."
  [token-sessao]
  (let [h (hex)
        md (MessageDigest/getInstance "SHA-256")]
    (.update md (.parseHex h prefixo-csrf))
    (.formatHex h (.digest md (.parseHex h token-sessao)))))

(defn csrf-confere?
  "Verdadeiro se `recebido` é o token anti-CSRF da sessão. Comparação em tempo
  constante (MessageDigest/isEqual)."
  [token-sessao recebido]
  (boolean
   (and (string? token-sessao) (re-matches #"[0-9a-f]{64}" token-sessao)
        (string? recebido) (re-matches #"[0-9a-f]{64}" recebido)
        (let [h (hex)]
          (MessageDigest/isEqual (.parseHex h (csrf token-sessao)) (.parseHex h recebido))))))

(defn- derivar
  "Chave PBKDF2 (byte[]) da `senha` com o sal `sal` (byte[])."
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
  MessageDigest/isEqual (tempo constante) sobre os arrays de bytes."
  [senha armazenado]
  (let [[esquema n sal esperado] (str/split (str armazenado) #"\$")]
    (if (and (= esquema "pbkdf2-sha256") n sal esperado)
      (let [h (hex)
            obtido (derivar senha (.parseHex h sal) (Long/parseLong n))]
        (MessageDigest/isEqual obtido (.parseHex h esperado)))
      false)))
