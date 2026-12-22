;; padaria.usuarios-test — validação, autorização e hash de senha (PBKDF2 via JCA).
(ns padaria.usuarios-test
  (:require [clojure.string :as str]
            [padaria.controller.usuarios :as ctl]
            [padaria.model.usuario :as usuario]
            [padaria.routes :as routes]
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

(defn- testar-csrf-e-ip []
  (let [sessao (apply str (repeat 32 "ab"))
        outra (apply str (repeat 32 "cd"))
        token (seg/csrf sessao)]
    (verificar "token anti-CSRF: 64 hex, fixo por sessão" [64 true token]
               [(count token) (boolean (re-matches #"[0-9a-f]{64}" token)) (seg/csrf sessao)])
    (verificar "token anti-CSRF difere entre sessões e do próprio cookie" [true true]
               [(not= token (seg/csrf outra)) (not= token sessao)])
    (verificar "confere o token certo e recusa o errado, vazio ou de outra sessão" [true false false false false]
               [(seg/csrf-confere? sessao token) (seg/csrf-confere? sessao (seg/csrf outra))
                (seg/csrf-confere? sessao nil) (seg/csrf-confere? sessao "") (seg/csrf-confere? nil token)]))
  (let [req (fn [confiar ip] {:config {:confiar-proxy confiar} :headers {:x-real-ip ip}})]
    (verificar "X-Real-IP só vale com proxy confiável" [nil "10.0.0.7" "2001:db8::1"]
               [(ctl/ip-cliente (req false "10.0.0.7")) (ctl/ip-cliente (req true " 10.0.0.7 "))
                (ctl/ip-cliente (req true "2001:db8::1"))])
    (verificar "X-Real-IP malformado é ignorado" [nil nil nil]
               [(ctl/ip-cliente (req true "1.2.3.4, 5.6.7.8")) (ctl/ip-cliente (req true "<script>"))
                (ctl/ip-cliente (req true nil))])))

(defn- testar-url-login []
  (verificar "destino padrão não leva parâmetro" ["/login" "/login"]
             [(routes/url-login "/painel") (routes/url-login "/")])
  (verificar "outros destinos mantêm a barra legível" "/login?proximo=/produtos/1"
             (routes/url-login "/produtos/1"))
  (verificar "caracteres especiais continuam codificados" "/login?proximo=/produtos/p%C3%A3o%3Fx%26y"
             (routes/url-login "/produtos/pão?x&y")))

(defn testar
  "Executa os casos de usuários e segurança."
  []
  (testar-validacao)
  (testar-autorizacao)
  (testar-seguranca)
  (testar-csrf-e-ip)
  (testar-url-login))
