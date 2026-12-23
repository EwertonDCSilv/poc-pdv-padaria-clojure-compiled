;; padaria.util.seguranca-test — testes unitários de padaria.seguranca.
(ns padaria.util.seguranca-test
  (:require [clojure.string :as str]
            [padaria.util.seguranca :as seg]
            [padaria.teste :refer [verificar]]))

(defn- testar-seguranca []
  (let [h1 (seg/hash-senha "padaria123")
        h2 (seg/hash-senha "padaria123")
        partes (str/split h1 #"\$")]
    (verificar "formato esquema$iterações$sal$hash" ["pbkdf2-sha256" "120000" 32 64]
               [(nth partes 0) (nth partes 1) (count (nth partes 2)) (count (nth partes 3))])
    (verificar "sal aleatório gera hashes diferentes" false (= h1 h2))
    (verificar "senha correta confere" true (seg/senha-confere? "padaria123" h1))
    (verificar "senha errada não confere" false (seg/senha-confere? "padaria124" h1))
    (verificar "hash malformado não confere" false (seg/senha-confere? "x" "md5$abc")))
  (let [t (seg/token)]
    (verificar "token tem 64 dígitos hex" true (boolean (re-matches #"[0-9a-f]{64}" t)))
    (verificar "tokens não se repetem" false (= t (seg/token)))))

(defn- testar-csrf []
  (let [sessao (apply str (repeat 32 "ab"))
        outra (apply str (repeat 32 "cd"))
        token (seg/csrf sessao)]
    (verificar "token anti-CSRF: 64 hex, fixo por sessão" [64 true token]
               [(count token) (boolean (re-matches #"[0-9a-f]{64}" token)) (seg/csrf sessao)])
    (verificar "token anti-CSRF difere entre sessões e do próprio cookie" [true true]
               [(not= token (seg/csrf outra)) (not= token sessao)])
    (verificar "confere o token certo e recusa o errado, vazio ou de outra sessão" [true false false false false]
               [(seg/csrf-confere? sessao token) (seg/csrf-confere? sessao (seg/csrf outra))
                (seg/csrf-confere? sessao nil) (seg/csrf-confere? sessao "") (seg/csrf-confere? nil token)])))

(defn testar
  "Executa os testes de padaria.seguranca."
  []
  (testar-seguranca)
  (testar-csrf))
