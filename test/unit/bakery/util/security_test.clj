;; bakery.util.security-test — testes unitários de bakery.security.
(ns bakery.util.security-test
  (:require [clojure.string :as str]
            [bakery.util.security :as sec]
            [bakery.test-support :refer [check]]))

(defn- test-security []
  (let [h1 (sec/hash-password "padaria123")
        h2 (sec/hash-password "padaria123")
        parts (str/split h1 #"\$")]
    (check "formato esquema$iterações$sal$hash" ["pbkdf2-sha256" "120000" 32 64]
               [(nth parts 0) (nth parts 1) (count (nth parts 2)) (count (nth parts 3))])
    (check "sal aleatório gera hashes diferentes" false (= h1 h2))
    (check "senha correta confere" true (sec/password-matches? "padaria123" h1))
    (check "senha errada não confere" false (sec/password-matches? "padaria124" h1))
    (check "hash malformado não confere" false (sec/password-matches? "x" "md5$abc")))
  (let [t (sec/token)]
    (check "token tem 64 dígitos hex" true (boolean (re-matches #"[0-9a-f]{64}" t)))
    (check "tokens não se repetem" false (= t (sec/token)))))

(defn- test-csrf []
  (let [session (apply str (repeat 32 "ab"))
        other (apply str (repeat 32 "cd"))
        token (sec/csrf session)]
    (check "token anti-CSRF: 64 hex, fixo por sessão" [64 true token]
               [(count token) (boolean (re-matches #"[0-9a-f]{64}" token)) (sec/csrf session)])
    (check "token anti-CSRF difere entre sessões e do próprio cookie" [true true]
               [(not= token (sec/csrf other)) (not= token session)])
    (check "confere o token certo e recusa o errado, vazio ou de outra sessão" [true false false false false]
               [(sec/csrf-matches? session token) (sec/csrf-matches? session (sec/csrf other))
                (sec/csrf-matches? session nil) (sec/csrf-matches? session "") (sec/csrf-matches? nil token)])))

(defn run-tests
  "Executa os testes de bakery.security."
  []
  (test-security)
  (test-csrf))
