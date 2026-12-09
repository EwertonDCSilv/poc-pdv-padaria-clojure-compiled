;; padaria.usuarios-test — validação, autorização e hash de senha (PBKDF2 via JCA).
(ns padaria.usuarios-test
  (:require [clojure.string :as str]
            [padaria.model.usuario :as usuario]
            [padaria.seguranca :as seg]
            [padaria.teste :refer [verificar]]))

(defn- testar-validacao []
  (verificar "usuário válido tem e-mail normalizado"
             {:usuario {:nome "Maria" :email "maria@padaria.local" :senha "segredo123" :papel "atendente"}}
             (usuario/validar {:nome " Maria " :email " Maria@Padaria.LOCAL "
                               :senha "segredo123" :papel "atendente"}))
  (let [r (usuario/validar {:nome "" :email "x" :senha "curta" :papel "root"})]
    (verificar "um erro por campo inválido" #{:nome :email :senha :papel} (into #{} (keys (:erros r))))
    (verificar "senha não volta para o formulário" false (contains? (:campos r) :senha))))

(defn- testar-autorizacao []
  (let [admin {:papel "admin"}
        atendente {:papel "atendente"}]
    (verificar "rota pública dispensa login" :permitido (usuario/autorizar :publico nil))
    (verificar "rota logada pede login" :login (usuario/autorizar :logado nil))
    (verificar "atendente acessa rota logada" :permitido (usuario/autorizar :logado atendente))
    (verificar "atendente é proibido em rota admin" :proibido (usuario/autorizar :admin atendente))
    (verificar "admin acessa rota admin" :permitido (usuario/autorizar :admin admin))
    (verificar "acesso desconhecido exige admin" :proibido (usuario/autorizar :outro atendente))
    (verificar "rota admin sem sessão pede login" :login (usuario/autorizar :admin nil))))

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

(defn testar
  "Executa os casos de usuários e segurança."
  []
  (testar-validacao)
  (testar-autorizacao)
  (testar-seguranca))
