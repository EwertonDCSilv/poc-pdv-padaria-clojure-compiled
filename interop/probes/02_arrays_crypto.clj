(ns probes.02-arrays-crypto
  (:require [sonda :refer [caso]])
  (:import (java.security MessageDigest SecureRandom)
           (javax.crypto SecretKeyFactory)
           (javax.crypto.spec PBEKeySpec)
           (java.util Base64 Arrays)))

(caso ".toCharArray em string" #(let [cs (.toCharArray "abc")] [(str cs) (count cs)]))
(caso "alength em char[] Java" #(alength (.toCharArray "abc")))
(caso ".getBytes UTF-8" #(count (.getBytes "pão" "UTF-8")))
(caso "byte-array nativa -> Arrays/toString" #(Arrays/toString (byte-array [1 2 3])))
(caso "MessageDigest SHA-256 hex" #(let [md (MessageDigest/getInstance "SHA-256")
                                        d (.digest md (.getBytes "padaria" "UTF-8"))]
                                    [(count d) (.encodeToString (Base64/getEncoder) d)]))
(caso "SecureRandom.nextBytes muta array nativa?"
      #(let [b (byte-array 8)]
         (.nextBytes (SecureRandom.) b)
         (vec b)))
(caso "SecureRandom.generateSeed (retorna byte[])"
      #(count (.generateSeed (SecureRandom.) 16)))
(caso "PBKDF2WithHmacSHA256"
      #(let [salt (.getBytes "sal-fixo-16bytes" "UTF-8")
             spec (PBEKeySpec. (.toCharArray "segredo") salt 10000 256)
             f (SecretKeyFactory/getInstance "PBKDF2WithHmacSHA256")
             k (.getEncoded (.generateSecret f spec))]
         (.encodeToString (Base64/getEncoder) k)))
(caso "MessageDigest/isEqual (comparação em tempo constante)"
      #(MessageDigest/isEqual (.getBytes "a" "UTF-8") (.getBytes "a" "UTF-8")))
(caso "Base64 decode -> bytes nativos" #(String. (.decode (Base64/getDecoder) "cMOjbw==") "UTF-8"))
(caso "aget em byte[] devolvido pelo Java" #(aget (.digest (MessageDigest/getInstance "MD5") (.getBytes "x" "UTF-8")) 0))
;; Contornos: manter os bytes do lado Java (handles), sem cruzar a ponte.
(caso "HexFormat .formatHex de byte[] Java" #(.formatHex (java.util.HexFormat/of) (.generateSeed (SecureRandom.) 4)))
(caso "HexFormat .parseHex -> handle byte[]" #(str (class (.parseHex (java.util.HexFormat/of) "cafe"))))
(caso "PBKDF2 com sal handle (generateSeed) e char[] handle"
      #(let [salt (.parseHex (java.util.HexFormat/of) "000102030405060708090a0b0c0d0e0f")
             spec (PBEKeySpec. (.toCharArray "segredo") salt 10000 256)
             k (.getEncoded (.generateSecret (SecretKeyFactory/getInstance "PBKDF2WithHmacSHA256") spec))]
         (.formatHex (java.util.HexFormat/of) k)))
(caso "MessageDigest/isEqual com dois handles" #(let [h (java.util.HexFormat/of)]
                                                 (MessageDigest/isEqual (.parseHex h "abcd") (.parseHex h "abcd"))))
(caso "SHA-256 de string via Charset/encode -> ByteBuffer"
      #(let [bb (.encode (java.nio.charset.Charset/forName "UTF-8") "padaria")]
         (str (class bb))))
(caso "Base64 (registro nativo) com byte[] Java" #(.encodeToString (Base64/getEncoder) (.generateSeed (SecureRandom.) 3)))
